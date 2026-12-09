"""Verify structured engine observations, standalone export and comparison input handling."""
import csv
import io
import json
import pathlib
import re
import subprocess
import tempfile
from support import CliCase, JAVA, ROOT, source

class ViewerTests(CliCase):
    def export(self,text,compare=None):
        with tempfile.TemporaryDirectory() as directory:
            folder=pathlib.Path(directory);primary=folder/'primary.metro';primary.write_text(text,encoding="utf-8",newline="\n")
            args=[JAVA,'-ea','-cp',str(ROOT/'build/classes'),'metroflow.Main','run',str(primary),'--html',str(folder/'replay.html'),'--csv',str(folder/'metrics.csv')]
            if compare is not None:
                baseline=folder/'baseline.metro';baseline.write_text(compare);args+=['--compare',str(baseline)]
            r=subprocess.run(args,capture_output=True,text=True,timeout=20)
            self.assertEqual(r.returncode,0,r.stderr)
            html=(folder/'replay.html').read_text()
            payload=re.search(r'<script id="replay-data" type="application/json">(.*?)</script>',html,re.S).group(1)
            return html,json.loads(payload),next(csv.DictReader(io.StringIO((folder/'metrics.csv').read_text())))

    def test_final_frame_matches_report(self):
        _,data,csvrow=self.export((ROOT/'examples/visual_demo.metro').read_text())
        run=data['runs'][0];frame=run['frames'][-1]
        self.assertEqual(str(frame['metrics']['completed']),csvrow['completed'])
        self.assertEqual(frame['metrics']['arrived'],run['summary']['passengers'])
        self.assertEqual(frame['metrics']['completed'],128)
        self.assertEqual(run['source'],(ROOT/'examples/visual_demo.metro').read_text())

    def test_replay_conserves_passengers_and_seats_at_every_frame(self):
        for example in ['visual_demo.metro','delay.metro','breakdown.metro','closure.metro']:
            with self.subTest(example=example):
                _,data,_=self.export((ROOT/'examples'/example).read_text())
                run=data['runs'][0];times=[]
                for f in run['frames']:
                    times.append(f['time']);m=f['metrics']
                    queue=sum(s['waiting']+s['transferring']+s['outside'] for s in f['stations'])
                    self.assertEqual(m['completed']+m['abandoned']+m['onVehicles']+queue,m['arrived'])
                    self.assertEqual(sum(s['load'] for s in f['services']),m['onVehicles'])
                    for s in f['stations']:self.assertEqual(s['occupancy'],sum(s[k] for k in ['waiting','transferring','boarding','exiting']))
                    for s in f['services']:self.assertLessEqual(s['load'],s['capacity'])
                self.assertEqual(times,sorted(set(times)))
                self.assertEqual(times[0],run['start']);self.assertEqual(times[-1],run['end'])

    def test_two_independent_comparison_runs(self):
        _,data,_=self.export((ROOT/'examples/visual_demo.metro').read_text(),(ROOT/'examples/visual_baseline.metro').read_text())
        a,b=data['runs'];self.assertEqual(a['summary']['passengers'],b['summary']['passengers'])
        self.assertEqual(a['summary']['completed'],128);self.assertEqual(b['summary']['completed'],120)
        self.assertTrue(any(e['type']=='DISPATCH' for e in a['events']))
        self.assertFalse(any(e['type']=='DISPATCH' for e in b['events']))
        self.assertLess(a['summary']['averageWait'],b['summary']['averageWait'])

    def test_source_labels_cannot_close_data_script(self):
        text=source().replace('network "test"','network "</script><script>window.injected=true</script>"')
        html,data,_=self.export(text)
        self.assertEqual(data['runs'][0]['name'],'</script><script>window.injected=true</script>')
        payload=re.search(r'<script id="replay-data" type="application/json">(.*?)</script>',html,re.S).group(1)
        self.assertNotIn('<',payload)
        self.assertNotIn('<script>window.injected',html)
        self.assertNotIn('__METROFLOW_DATA__',html)

    def test_records_disruption_and_vehicle_state(self):
        _,data,_=self.export(source(declarations='trip bus on R using plain at 07:00',events='event at 07:01 breakdown plain'))
        run=data['runs'][0]
        self.assertTrue(any(e['type']=='BREAKDOWN' for e in run['events']))
        self.assertEqual(run['frames'][-1]['services'][0]['status'],'broken')

    def test_delays_do_not_change_recorded_leg_interpolation_backwards(self):
        _,data,_=self.export((ROOT/'examples/delay.metro').read_text())
        leg=[s for f in data['runs'][0]['frames'] for s in f['services'] if s['id']=='feeder' and s['from']=='Central' and s['target']=='Junction']
        self.assertTrue(leg)
        self.assertEqual({s['arrivalAt'] for s in leg},{7*3600+10*60})

    def test_broken_vehicle_records_fixed_breakdown_time(self):
        text=source(declarations='trip bus on R using plain at 07:00',events='event at 07:01 breakdown plain')
        _,data,_=self.export(text)
        broken=[s for f in data['runs'][0]['frames'] for s in f['services'] if s['status']=='broken']
        self.assertTrue(broken)
        self.assertEqual({s['frozenAt'] for s in broken},{7*3600+60})

    def test_standalone_has_no_external_asset_dependencies(self):
        html,_,_=self.export(source())
        self.assertNotRegex(html,r'<script[^>]+src=')
        self.assertNotRegex(html,r'<link[^>]+href=')
        self.assertNotIn('fetch(',html)

    def test_export_repeatability(self):
        a,_,_=self.export(source());b,_,_=self.export(source());self.assertEqual(a,b)

    def test_compare_requires_html_and_inputs_are_protected(self):
        with tempfile.TemporaryDirectory() as d:
            f=pathlib.Path(d)/'program.metro';text=source();f.write_text(text)
            base=[JAVA,'-cp',str(ROOT/'build/classes'),'metroflow.Main','run',str(f)]
            r=subprocess.run(base+['--compare',str(f)],capture_output=True,text=True)
            self.assertEqual(r.returncode,1);self.assertIn('--compare requires --html',r.stderr)
            r=subprocess.run(base+['--html',str(f)],capture_output=True,text=True)
            self.assertEqual(r.returncode,1);self.assertEqual(f.read_text(),text)
