"""Behavioral tests for forecasts, bounded resource decisions and counterfactual recommendations."""
import json
import pathlib
import subprocess
import tempfile
from support import CliCase, JAVA, ROOT, source


def control(code, options=''):
    return code.replace('run scenario', f'controller assistant {{ {options} }}\nrun scenario', 1)


class DecisionTests(CliCase):
    def analyze(self, code):
        with tempfile.TemporaryDirectory() as directory:
            folder = pathlib.Path(directory)
            path = folder / 'input.metro'
            path.write_text(code, encoding='utf-8')
            result = subprocess.run([JAVA, '-ea', '-cp', str(ROOT/'build/classes'),
                'metroflow.Main', 'advise', str(path), '--json', str(folder/'report.json'),
                '--output', str(folder/'recommended.metro')], capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stderr)
            return json.loads((folder/'report.json').read_text()), (folder/'recommended.metro').read_text()

    def test_relief_improves_completed_and_total_wait(self):
        data, recommended = self.analyze((ROOT/'examples/adaptive.metro').read_text())
        self.assertEqual(data['baseline']['completed'], 80)
        self.assertEqual(data['controlled']['completed'], 120)
        self.assertEqual(data['controlled']['unserved'], 0)
        self.assertEqual(data['queueWaitSavedSeconds'], 84000)
        self.assertEqual(data['recommended'], 'controller')
        _, run = self.ok(recommended)
        self.assertEqual(int(run['report'][0]['completed']), 120)

    def test_connection_hold_accounts_for_alighting_and_walk(self):
        data, _ = self.analyze((ROOT/'examples/adaptive_transfer.metro').read_text())
        self.assertEqual(data['baseline']['completed'], 0)
        self.assertEqual(data['controlled']['completed'], 20)
        holds = [d for d in data['decisions'] if d['action'] == 'hold']
        self.assertEqual(len(holds), 1)
        self.assertEqual(holds[0]['seconds'], 270)

    def test_hold_forecast_respects_horizon(self):
        code=(ROOT/'examples/adaptive_transfer.metro').read_text().replace('horizon 10', 'horizon 1')
        text, data = self.ok(code)
        self.assertNotIn('CONTROLLER HOLD', text)
        self.assertEqual(data['report'][0]['completed'], '0')

    def test_hold_does_not_push_estimated_completion_past_end(self):
        code = source(station='min_dwell 30 seconds', declarations='trip t on R using plain at 07:28',
            demand='demand first from A to B group_size 5 at 07:28\n'
                'demand later from A to B group_size 5 at 07:29')
        text, data = self.ok(control(code))
        self.assertNotIn('CONTROLLER HOLD', text)
        self.assertEqual(data['report'][0]['completed'], '5')

    def test_timely_existing_capacity_avoids_dispatch(self):
        code = source(declarations='depot Yard spare extra at Yard capacity 10\ntrip t on R using plain at 07:02')
        text, data = self.ok(control(code))
        self.assertNotIn('CONTROLLER DISPATCH', text)
        self.assertEqual(data['report'][0]['completed'], '10')

    def test_forecast_launches_in_time_for_downstream_station(self):
        code = '''network "downstream" {
station A station B station C
route R: A -> B -> C travel 2 minutes
depot Yard spare extra at Yard capacity 10
demand d from B to C group_size 10 at 07:05
}
run scenario "downstream" from 07:00 to 07:20'''
        text, data = self.ok(control(code, 'max_hold 0 seconds'))
        self.assertIn('spare scheduled at 07:03', text)
        self.assertEqual(data['report'][0]['completed'], '10')
        self.assertEqual(data['report'][0]['average_wait_minutes'], '0.00')

    def test_accessibility_is_a_hard_constraint(self):
        code = source(declarations='depot Yard spare extra at Yard capacity 100',
                      demand='demand d from A to B group_size 10 at 07:00 accessible')
        text, data = self.ok(control(code))
        self.assertNotIn('CONTROLLER DISPATCH', text)
        self.assertIn('CONTROLLER FORECAST', text)
        self.assertEqual(data['report'][0]['unserved'], '10')

    def test_equal_benefit_preserves_accessible_spare_for_later_need(self):
        code = source(declarations='''depot Yard
spare assisted at Yard capacity 10 accessible spare ordinary at Yard capacity 10''',
            demand='demand first from A to B group_size 10 at 07:00\n'
                'demand later from A to B group_size 10 at 07:02 accessible')
        text, data = self.ok(control(code, 'max_hold 0 seconds'))
        dispatches=[line for line in text.splitlines() if 'CONTROLLER DISPATCH' in line]
        self.assertIn('DISPATCH ordinary', dispatches[0])
        self.assertEqual(data['report'][0]['completed'], '20')

    def test_reserve_keeps_spare_available(self):
        text, data = self.ok(control(source(declarations='depot Yard spare extra at Yard capacity 10'), 'reserve 1'))
        self.assertNotIn('CONTROLLER DISPATCH', text)
        self.assertEqual(data['report'][0]['vehicles_used'], '0')

    def test_overlapping_routes_do_not_double_count_demand(self):
        code = source(declarations='''route Other: A -> B travel 2 minutes
depot Yard spare first at Yard capacity 10 spare second at Yard capacity 10''')
        text, data = self.ok(control(code))
        self.assertEqual(text.count('CONTROLLER DISPATCH'), 1)
        self.assertEqual(data['report'][0]['completed'], '10')

    def test_explicit_policy_owns_its_spare(self):
        code = source(declarations='depot Yard spare extra at Yard capacity 10', events='''
policy manual priority 50 { when queue R > 100 then dispatch extra to R }''')
        text, data = self.ok(control(code))
        self.assertNotIn('CONTROLLER DISPATCH', text)
        self.assertEqual(data['report'][0]['unserved'], '10')

    def test_closed_route_and_broken_spare_are_not_dispatched(self):
        for event in ['event at 07:00 close B', 'event at 07:00 breakdown extra']:
            with self.subTest(event=event):
                code = source(declarations='depot Yard spare extra at Yard capacity 10', events=event)
                text, data = self.ok(control(code))
                self.assertNotIn('CONTROLLER DISPATCH', text)
                self.assertEqual(data['report'][0]['unserved'], '10')

    def test_explicit_hold_policy_is_not_overridden(self):
        code = (ROOT/'examples/adaptive_transfer.metro').read_text()
        code = code.replace('controller connections', '''policy manual priority 50 {
when delayed feeder > 2 minutes then hold connection for 1 minutes
}
controller connections''')
        text, data = self.ok(code)
        self.assertNotIn('CONTROLLER HOLD connection', text)
        self.assertEqual(data['report'][0]['completed'], '0')

    def test_open_doors_wait_for_forecast_arrivals_within_dwell(self):
        code = source(station='boarding_rate 60 per_minute min_dwell 30 seconds max_dwell 120 seconds',
            declarations='vehicle big on R capacity 30 trip t on R using big at 07:00',
            demand='demand first from A to B group_size 10 at 07:00\ndemand later from A to B group_size 10 at 07:01')
        data, _ = self.analyze(control(code))
        self.assertEqual(data['baseline']['completed'], 10)
        self.assertEqual(data['controlled']['completed'], 20)
        self.assertLessEqual(data['controlled']['controllerHoldSeconds'], 60)

    def test_hold_cannot_extend_original_dwell_deadline(self):
        code = source(station='boarding_rate 60 per_minute min_dwell 30 seconds max_dwell 50 seconds',
            declarations='vehicle big on R capacity 30 trip t on R using big at 07:00',
            demand='demand first from A to B group_size 10 at 07:00\ndemand later from A to B group_size 10 at 07:01')
        text, data = self.ok(control(code))
        self.assertNotIn('CONTROLLER HOLD', text)
        self.assertEqual(data['report'][0]['completed'], '10')

    def test_full_vehicle_is_not_held(self):
        code = source(station='min_dwell 30 seconds', declarations='trip t on R using plain at 07:00',
            demand='demand first from A to B group_size 10 at 07:00\ndemand later from A to B group_size 10 at 07:01')
        text, _ = self.ok(control(code))
        self.assertNotIn('CONTROLLER HOLD', text)

    def test_costly_hold_is_rejected(self):
        code = source(station='min_dwell 30 seconds',
            declarations='vehicle big on R capacity 120 trip t on R using big at 07:00',
            demand='demand first from A to B group_size 100 at 07:00\ndemand later from A to B group_size 1 at 07:01')
        text, _ = self.ok(control(code))
        self.assertNotIn('CONTROLLER HOLD', text)

    def test_hold_does_not_block_feeder_from_last_berth(self):
        code = '''network "berths" {
station A station Hub berths 1 min_dwell 30 seconds station B
route Feeder: A -> Hub travel 1 minutes
route Connection: Hub -> B travel 1 minutes
vehicle f on Feeder capacity 10 vehicle c on Connection capacity 10
trip feeder on Feeder using f at 07:00
trip connector on Connection using c at 07:00
demand d from A to B via Hub group_size 10 at 07:00
}
run scenario "berths" from 07:00 to 07:10'''
        text, _ = self.ok(control(code, 'max_hold 0 seconds').replace('max_hold 0', 'max_hold 60'))
        # A first-departure hold can defer berth entry; once occupying the last berth,
        # it must not wait for an inbound feeder that needs that same berth.
        self.assertNotIn('CONTROLLER HOLD connector', text)

    def test_same_time_arrival_can_board_after_explained_one_second_hold(self):
        code = source(station='min_dwell 60 seconds', declarations='trip t on R using plain at 07:00',
            demand='demand first from A to B group_size 5 at 07:00\n'
                'demand later from A to B group_size 5 at 07:01')
        data, _ = self.analyze(control(code))
        self.assertEqual(data['baseline']['completed'], 5)
        self.assertEqual(data['controlled']['completed'], 10)
        self.assertEqual(data['controlled']['controllerHoldSeconds'], 1)

    def test_no_improvement_keeps_baseline_and_ties_are_stable(self):
        data, recommended = self.analyze(source(declarations='trip t on R using plain at 07:00'))
        self.assertEqual(data['recommended'], 'baseline')
        self.assertNotIn('controller ', recommended)

    def test_decisions_and_recommendation_are_reproducible(self):
        code = (ROOT/'examples/adaptive.metro').read_text()
        self.assertEqual(self.analyze(code), self.analyze(code))

    def test_controller_settings_are_validated(self):
        for option, message in [('horizon 0 minutes','horizon'), ('horizon 61 minutes','horizon'),
                ('max_wait 0 minutes','max_wait'), ('max_hold 301 seconds','max_hold'),
                ('cooldown 0 minutes','cooldown'), ('objective magic','objective'),
                ('reserve 0 reserve 1','duplicate'), ('mystery 1','unknown controller')]:
            with self.subTest(option=option): self.bad(control(source(), option), message)

    def test_forecast_controller_uses_minute_reviews_not_second_polling(self):
        _, data = self.ok(control(source(demand=''), 'max_hold 0 seconds'))
        self.assertLessEqual(int(data['report'][0]['event_timestamps']), 31)

    def test_cumulative_hold_is_bounded(self):
        code = source(station='boarding_rate 60 per_minute min_dwell 30 seconds max_dwell 300 seconds',
            declarations='vehicle big on R capacity 100 trip t on R using big at 07:00',
            demand='demand d from A to B group_size 30 between 07:00 and 07:03')
        _, data = self.ok(control(code, 'max_hold 40 seconds'))
        self.assertLessEqual(int(data['report'][0]['controller_hold_seconds']), 40)
