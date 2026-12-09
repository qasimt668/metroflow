from support import CliCase, ROOT, source

class TransitTests(CliCase):
    def test_examples_are_repeatable(self):
        for path in sorted((ROOT/'examples').glob('*.metro')):
            with self.subTest(example=path.name):
                out,data=self.ok(path.read_text());again,other=self.ok(path.read_text());self.assertEqual(out,again);self.assertEqual(data,other);self.assertEqual(data['report'][0]['unserved'],'8' if path.name=='visual_baseline.metro' else '0')

    def test_normal_metrics(self):
        _,data=self.ok((ROOT/'examples/normal.metro').read_text());row=data['report'][0]
        self.assertEqual(row['completed'],'20');self.assertEqual(row['average_wait_minutes'],'5.00')

    def test_partial_boarding_and_capacity(self):
        out,data=self.ok(source(declarations='trip bus on R using plain at 07:00',demand='demand d from A to B group_size 15 at 07:00'))
        self.assertEqual(data['report'][0]['completed'],'10');self.assertEqual(data['report'][0]['unserved'],'5');self.assertIn('DENIED d riders=5',out)

    def test_accessibility(self):
        out,data=self.ok(source(declarations='trip bus on R using plain at 07:00',demand='demand d from A to B group_size 5 at 07:00 accessible'))
        self.assertEqual(data['report'][0]['completed'],'0');self.assertNotIn('BOARD d',out)

    def test_priority_conflict_and_ties(self):
        for first,second,winner in [(10,1,'one'),(5,5,'one'),(1,10,'two')]:
            with self.subTest(priorities=(first,second)):
                out,_=self.ok(source(declarations='depot D spare extra at D capacity 10',events=f'policy one priority {first} {{when queue R > 0 then dispatch extra to R}} policy two priority {second} {{when queue R > 0 then dispatch extra to R}}'))
                self.assertEqual(out.count('DISPATCH extra'),1);self.assertIn('reason='+winner,out);self.assertIn('CONFLICT',out)

    def test_closure_blocks_and_bypass_restores_service(self):
        base=source(declarations='trip bus on R using plain at 07:00',events='event at 07:00 close B')
        out,data=self.ok(base);self.assertIn('BLOCKED bus',out);self.assertEqual(data['report'][0]['unserved'],'10')
        # A passenger destination cannot be bypassed; a closed intermediate stop can.
        text=base.replace('station B','station B station Mid').replace('A -> B','A -> Mid -> B').replace('close B','close Mid').replace('run scenario','policy avoid priority 10 {when closed Mid then reroute R around Mid}\nrun scenario')
        _,data=self.ok(text);self.assertEqual(data['report'][0]['completed'],'10')

    def test_breakdown_after_boarding_strands_riders(self):
        out,data=self.ok(source(declarations='trip bus on R using plain at 07:00',events='event at 07:01 breakdown plain'))
        self.assertIn('STRANDED d riders=10',out);self.assertEqual(data['report'][0]['unserved'],'10')

    def test_delay_creates_runtime_vehicle_conflict(self):
        out,_=self.ok(source(declarations='trip first on R using plain at 07:00 trip second on R using plain at 07:03',events='event at 07:01 delay first for 5 minutes'))
        self.assertIn('CANCEL second reason=vehicle still assigned to first',out)

    def test_transfer_hold_changes_outcome(self):
        text=(ROOT/'examples/delay.metro').read_text();_,data=self.ok(text);self.assertEqual(data['report'][0]['completed'],'20')
        text=text[:text.index('policy protect_transfer')]+text[text.index('run scenario'):]
        _,data=self.ok(text);self.assertEqual(data['report'][0]['missed_transfers'],'20');self.assertEqual(data['report'][0]['completed'],'0')

    def test_transfer_same_minute_and_walking_constraint(self):
        text=(ROOT/'examples/delay.metro').read_text();text=text[:text.index('event at')]+'run scenario "transfer" from 07:00 to 07:30';text=text.replace('at 07:06','at 07:05')
        _,data=self.ok(text);self.assertEqual(data['report'][0]['completed'],'20')
        _,data=self.ok(text.replace('stop Junction','stop Junction transfer_time 90 seconds'));self.assertEqual(data['report'][0]['completed'],'0')

    def test_dwell_rates_and_cap(self):
        for maximum,expected in [(100,30),(50,20)]:
            with self.subTest(cap=maximum):
                out,data=self.ok(source(declarations='vehicle big on R capacity 100 trip bus on R using big at 07:00',demand='demand d from A to B group_size 30 at 07:00',station=f'boarding_rate 30 per_minute min_dwell 10 seconds max_dwell {maximum} seconds'))
                self.assertEqual(data['report'][0]['completed'],str(expected));self.assertIn('DWELL bus at=A seconds='+str(10+expected*2),out)

    def test_concurrent_buses_and_berth_priorities(self):
        out,data=self.ok(source(declarations='vehicle other on R capacity 10 trip low on R using plain at 07:00 priority 1 trip high on R using other at 07:00 priority 10',demand='demand d from A to B group_size 20 at 07:00',station='berths 1 boarding_rate 10 per_minute'))
        self.assertIn('07:00 BOARD d riders=10 trip=high',out);self.assertIn('07:01 BOARD d riders=10 trip=low',out);self.assertEqual(data['report'][0]['berth_wait_seconds'],'60')

    def test_capacity_admission_and_outside_queues(self):
        out,data=self.ok(source(declarations='trip one on R using plain at 07:00 trip two on R using plain at 07:03',demand='demand d from A to B group_size 15 at 07:00',station='capacity 10 boarding_rate 10 per_minute'))
        row=next(s for s in data['stations'] if s['station']=='A');self.assertEqual(row['peak_outside'],'5');self.assertEqual(row['peak_occupancy'],'10');self.assertEqual(data['report'][0]['completed'],'15')

    def test_passenger_priority_aging(self):
        demand='demand old from A to B group_size 10 at 07:00 priority 0 demand newgroup from A to B group_size 10 at 07:03 priority 2'
        out,_=self.ok(source(declarations='trip bus on R using plain at 07:05',demand=demand,station='aging 1 minutes'));self.assertIn('BOARD old',out);self.assertNotIn('BOARD newgroup',out)
        out,_=self.ok(source(declarations='trip bus on R using plain at 07:05',demand=demand));self.assertIn('BOARD newgroup',out)

    def test_abandonment_and_exact_deadline(self):
        _,data=self.ok(source(demand='demand d from A to B group_size 10 at 07:00 max_wait 2 minutes',station='capacity 5'));self.assertEqual(data['report'][0]['abandoned'],'10')
        _,data=self.ok(source(declarations='trip bus on R using plain at 07:02',demand='demand d from A to B group_size 10 at 07:00 max_wait 2 minutes'));self.assertEqual(data['report'][0]['abandoned'],'0');self.assertEqual(data['report'][0]['completed'],'10')

    def test_window_distribution(self):
        out,data=self.ok(source(declarations='vehicle big on R capacity 30 trip bus on R using big at 07:05',demand='demand d from A to B group_size 23 between 07:00 and 07:04'))
        self.assertEqual(out.count('ARRIVE d'),5);self.assertEqual(data['report'][0]['completed'],'23')

    def test_cooldown_and_event_clock(self):
        out,data=self.ok(source(events='policy alert priority 1 cooldown 2 minutes {when longest_wait A > 1 minutes then notify "wait"}').replace('to 07:30','to 07:06'))
        for time in ['07:01:01','07:03:01','07:05:01']:self.assertIn(time+' POLICY alert',out)
        def stamp(row):
            parts=[int(n) for n in row['time'].split(':')];return parts[0]*3600+parts[1]*60+(parts[2] if len(parts)>2 else 0)
        stamps=list(map(stamp,data['timeline']));self.assertEqual(stamps,sorted(stamps))

    def test_continuous_boarding(self):
        out,data=self.ok(source(declarations='vehicle big on R capacity 30 trip bus on R using big at 07:00',demand='demand early from A to B group_size 10 at 07:00 demand late from A to B group_size 10 at 07:01',station='boarding_rate 60 per_minute min_dwell 70 seconds max_dwell 120 seconds'))
        self.assertIn('DOORS_EXTENDED bus until=07:01:30',out);self.assertEqual(data['report'][0]['completed'],'20')

    def test_closing_doors_and_original_deadline(self):
        _,data=self.ok(source(declarations='trip bus on R using plain at 07:00',demand='demand late from A to B group_size 10 at 07:01',station='min_dwell 60 seconds'));self.assertEqual(data['report'][0]['completed'],'0')
        _,data=self.ok(source(declarations='vehicle big on R capacity 100 trip bus on R using big at 07:00',demand='demand late from A to B group_size 100 at 07:01',station='min_dwell 70 seconds max_dwell 100 seconds boarding_rate 60 per_minute'));self.assertEqual(data['report'][0]['completed'],'30')

    def test_alighting_exit_and_overflow(self):
        text=source(declarations='trip bus on R using plain at 07:00').replace('station B','station B capacity 5 alighting_rate 10 per_minute exit_time 60 seconds max_dwell 10 seconds')
        out,data=self.ok(text);self.assertIn('DWELL_OVERRIDE bus',out);self.assertIn('07:03 EXIT B riders=10',out);row=next(s for s in data['stations'] if s['station']=='B');self.assertEqual(row['peak_occupancy'],'10')

    def test_station_metrics_unicode_and_csv(self):
        text=source(declarations='trip bus on R using plain at 07:00').replace('station A','station "München, Hbf"').replace('R: A ->','R: "München, Hbf" ->').replace('from A to','from "München, Hbf" to')
        _,data=self.ok(text);self.assertIn('München, Hbf',[s['station'] for s in data['stations']])

    def test_network_semantic_and_lexical_errors(self):
        for before,after,message in [('capacity 10','capacity 0','capacity must be positive'),('A -> B','A -> Missing','unknown stop'),('travel 1','travel 0','travel must be'),('from A to B','from B to A','no directed route'),('group_size 10','group_size 0','group_size must be positive'),('07:00','27:00','time must be'),('station A','station A berths 0','berths must be positive')]:
            with self.subTest(message=message):self.bad(source().replace(before,after),message)
        self.bad(source()+'@','unexpected character')

    def test_large_passenger_conservation(self):
        declarations='\n'.join(f'vehicle b{i} on R capacity 100 trip t{i} on R using b{i} at 07:00' for i in range(100))
        _,data=self.ok(source(declarations=declarations,demand='demand d from A to B group_size 10000 at 07:00',station='berths 5 boarding_rate 120 per_minute max_dwell 50 seconds'))
        self.assertEqual(data['report'][0]['completed'],'10000');self.assertTrue(all(int(r['active_berths'])<=5 for r in data['timeline'] if r['station']=='A'))
