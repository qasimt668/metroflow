"""Exercise the actual local Java GUI server and reproducible demand through HTTP."""
import csv
import io
import json
import pathlib
import queue
import re
import subprocess
import tempfile
import threading
import unittest
import urllib.error
import urllib.parse
import urllib.request
from support import JAVA, ROOT, source

class StudioTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.process=subprocess.Popen([JAVA,'-ea','-cp',str(ROOT/'build/classes'),'metroflow.Main','gui','--port','0'],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding='utf-8')
        lines=queue.Queue()
        def reader():
            for line in cls.process.stdout:lines.put(line)
        threading.Thread(target=reader,daemon=True).start()
        try:
            line=lines.get(timeout=10)
            match=re.search(r'http://127\.0\.0\.1:\d+',line)
            if not match:raise RuntimeError('GUI failed to start: '+line)
            cls.url=match.group(0)
        except Exception:
            cls.process.terminate();cls.process.wait(timeout=5);raise
        cls.program=(ROOT/'examples/studio_example.metro').read_text()
    @classmethod
    def tearDownClass(cls):
        cls.process.terminate()
        try:cls.process.wait(timeout=5)
        except subprocess.TimeoutExpired:cls.process.kill();cls.process.wait()
        cls.process.stdout.close()
    def request(self,path='/',body=None,headers=None,raw=None):
        data=urllib.parse.urlencode(body).encode() if body is not None else raw
        h={'Content-Type':'application/x-www-form-urlencoded; charset=utf-8'} if data is not None else {}
        h.update(headers or {})
        req=urllib.request.Request(self.url+path,data=data,headers=h)
        try:response=urllib.request.urlopen(req,timeout=20)
        except urllib.error.HTTPError as e:response=e
        with response:
            text=response.read().decode('utf-8')
            return response.status,{k.lower():v for k,v in response.headers.items()},json.loads(text) if response.headers.get_content_type()=='application/json' else text
    def run_program(self,code=None,**settings):
        payload={'source':code or self.program,'random':'true','seed':'42','minimum':'20','maximum':'80','spread':'5'}
        payload.update(settings)
        status,_,data=self.request('/api/run',payload)
        self.assertEqual(status,200,data)
        return data

    def test_studio_and_bundled_examples(self):
        status,headers,html=self.request()
        self.assertEqual(status,200);self.assertIn('Editable MetroFlow program',html)
        self.assertEqual(headers['x-content-type-options'],'nosniff')
        status,_,examples=self.request('/api/examples')
        self.assertEqual(status,200)
        self.assertEqual(examples['examples'][0]['id'],'studio_example')
        self.assertIn('class AccessibleBus',next(e['source'] for e in examples['examples'] if e['id']=='oop'))

    def test_auto_port_allows_another_studio_without_collisions(self):
        process=subprocess.Popen([JAVA,'-ea','-cp',str(ROOT/'build/classes'),
            'metroflow.Main','gui','--port','0'],stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,text=True,encoding='utf-8')
        lines=queue.Queue()
        def reader():
            for line in process.stdout: lines.put(line)
        thread=threading.Thread(target=reader,daemon=True)
        thread.start()
        try:
            line=lines.get(timeout=10)
            match=re.search(r'http://127\.0\.0\.1:\d+',line)
            self.assertIsNotNone(match,line)
            address=match.group(0)
            self.assertNotEqual(address,self.url)
            with urllib.request.urlopen(address+'/api/examples',timeout=10) as response:
                self.assertEqual(response.status,200)
                self.assertTrue(json.load(response)['examples'])
        finally:
            process.terminate()
            try: process.wait(timeout=5)
            except subprocess.TimeoutExpired: process.kill();process.wait(timeout=5)
            thread.join(timeout=5)
            process.stdout.close()

    def test_each_station_gets_feasible_random_demand(self):
        data=self.run_program()
        self.assertTrue(data['randomized']);self.assertEqual(data['seed'],42)
        self.assertEqual(len(data['plan']),5)
        self.assertTrue(all(20<=r['passengers']<=80 for r in data['plan']))
        self.assertTrue(all(r['destination']!=r['station'] for r in data['plan']))
        self.assertEqual(sum(r['passengers'] for r in data['plan']),data['summary']['passengers'])
        self.assertIn('seed 42',data['generatedSource'])
        self.assertIn('generated_riders_',data['generatedSource'])
        self.assertNotIn('demand "commuters"',data['generatedSource'])

    def test_fixed_seed_is_reproducible(self):
        a=self.run_program();b=self.run_program()
        self.assertEqual(a['plan'],b['plan']);self.assertEqual(a['summary'],b['summary'])
        self.assertEqual(a['html'],b['html']);self.assertEqual(a['generatedSource'],b['generatedSource'])

    def test_new_seed_changes_demand(self):
        self.assertNotEqual(self.run_program(seed='42')['plan'],self.run_program(seed='43')['plan'])

    def test_fixed_range_and_zero_draws(self):
        data=self.run_program(minimum='37',maximum='37',spread='0')
        self.assertTrue(all(r['passengers']==37 for r in data['plan']))
        data=self.run_program(minimum='0',maximum='0')
        self.assertEqual(data['summary']['passengers'],0)
        self.assertTrue(all(r['passengers']==0 for r in data['plan']))

    def test_terminals_are_reported_without_impossible_journeys(self):
        data=self.run_program((ROOT/'examples/visual_demo.metro').read_text())
        terminals=[r for r in data['plan'] if r['station'] in ['University','Hospital']]
        self.assertEqual(len(terminals),2)
        self.assertTrue(all(r['passengers']==0 and 'No outbound route' in r['reason'] for r in terminals))

    def test_declared_mode_preserves_groups_and_ignores_random_settings(self):
        data=self.run_program(random='false',seed='not-a-seed',minimum='bad',maximum='bad')
        self.assertFalse(data['randomized']);self.assertEqual(data['summary']['passengers'],170)
        self.assertNotIn('generated_riders_',data['generatedSource'])
        self.assertIn('accessible priority 3',data['generatedSource'])

    def test_generated_program_reproduces_gui_run(self):
        data=self.run_program()
        again=self.run_program(data['generatedSource'],random='false')
        self.assertEqual(data['summary'],again['summary'])
        with tempfile.TemporaryDirectory() as d:
            path=pathlib.Path(d)/'generated.metro';path.write_text(data['generatedSource'],encoding='utf-8')
            result=subprocess.run([JAVA,'-cp',str(ROOT/'build/classes'),'metroflow.Main','check',str(path)],capture_output=True,text=True)
            self.assertEqual(result.returncode,0,result.stderr)

    def test_expanded_oop_roundtrip(self):
        data=self.run_program((ROOT/'examples/oop.metro').read_text(),random='false')
        self.assertNotIn('class CityBus',data['generatedSource'])
        self.assertEqual(data['summary'],self.run_program(data['generatedSource'],random='false')['summary'])

    def test_parser_error_has_line_and_column(self):
        status,_,error=self.request('/api/run',{'source':'network "bad" { station A route R: A -> Missing travel 1 minutes } run scenario "bad" from 07:00 to 08:00','random':'false'})
        self.assertEqual(status,422);self.assertIn('unknown stop',error['error'])
        self.assertGreater(error['line'],0);self.assertGreater(error['column'],0)

    def test_invalid_random_settings_rejected(self):
        for override in [{'minimum':'-1'},{'maximum':'1'},{'maximum':'5001'},{'spread':'61'},{'seed':'-1'},{'seed':'2147483648'},{'seed':'NaN'},{'random':'maybe'}]:
            with self.subTest(settings=override):
                fields={'source':self.program,'random':'true','seed':'42','minimum':'20','maximum':'80','spread':'0'};fields.update(override)
                status,_,error=self.request('/api/run',fields)
                self.assertEqual(status,422);self.assertIn('error',error)

    def test_nonlocal_origin_and_host_rejected(self):
        for headers in [{'Origin':'https://example.com'},{'Host':'evil.example:3000'},{'Sec-Fetch-Site':'cross-site'}]:
            with self.subTest(headers=headers):
                status,_,_=self.request('/api/run',{'source':self.program},headers=headers)
                self.assertEqual(status,403)
        status,_,_=self.request('/api/run',{'source':self.program,'random':'false'},headers={'Origin':self.url})
        self.assertEqual(status,200)

    def test_request_limits_and_invalid_media_type(self):
        status,_,_=self.request('/api/run',raw=b'x'*300001)
        self.assertEqual(status,413)
        status,_,_=self.request('/api/run',raw=b'{}',headers={'Content-Type':'application/json'})
        self.assertEqual(status,415)
        status,_,error=self.request('/api/run',{'source':source().replace('to 07:30','to 15:30'),'random':'false'})
        self.assertEqual(status,422);self.assertIn('GUI limit',error['error'])

    def test_expanded_arrival_batch_budget(self):
        demands=' '.join(f'demand crowd{i} from A to B group_size 10000 between 07:00 and 13:00' for i in range(20))
        code=source(demand=demands).replace('to 07:30','to 13:00')
        status,_,error=self.request('/api/run',{'source':code,'random':'false'})
        self.assertEqual(status,422)
        self.assertIn('arrival batches',error['error'])
        # Replacing that demand with a small draw is allowed: the budget checks the actual run.
        self.run_program(code,random='true')

    def test_repeated_form_fields_and_filesystem_paths_rejected(self):
        status,_,_=self.request('/api/run',raw=b'source=a&source=b')
        self.assertEqual(status,422)
        for path in ['/src/metroflow/Main.java','/.git/config','/api/../README.md']:
            with self.subTest(path=path):self.assertEqual(self.request(path)[0],404)

    def test_zero_spread_and_window_are_serialized(self):
        no_window=self.run_program(spread='0')['generatedSource']
        with_window=self.run_program(spread='5')['generatedSource']
        self.assertIn('at 07:00 priority 0',no_window)
        self.assertIn('between 07:00 and 07:05 priority 0',with_window)

    def test_names_are_safe_in_generated_source_and_html(self):
        code=source().replace('network "test"','network "</script><img src=x onerror=alert(1)>"')
        data=self.run_program(code,random='false')
        self.assertNotIn('</script><img src=x',data['html'])
        self.assertIn('\\u003c/script',data['html'])
        again=self.run_program(data['generatedSource'],random='false')
        self.assertEqual(data['summary'],again['summary'])

    def test_controller_comparison_and_generated_roundtrip(self):
        code=(ROOT/'examples/adaptive.metro').read_text()
        data=self.run_program(code,random='false',control='compare')
        self.assertTrue(data['controllerEnabled'])
        self.assertEqual(data['comparison']['baseline']['completed'],80)
        self.assertEqual(data['summary']['completed'],120)
        self.assertTrue(any(d['action']=='dispatch' for d in data['decisions']))
        again=self.run_program(data['generatedSource'],random='false')
        self.assertEqual(data['summary'],again['summary'])
        self.assertEqual(data['decisions'],again['decisions'])
        disabled=self.run_program(code,random='false',control='off')
        self.assertFalse(disabled['controllerEnabled'])
        self.assertEqual(disabled['summary']['completed'],80)
        self.assertNotIn('controller ',disabled['generatedSource'])

    def test_controller_mode_validation_and_default_enable(self):
        status,_,error=self.request('/api/run',{'source':self.program,'control':'magic'})
        self.assertEqual(status,422)
        self.assertIn('control must',error['error'])
        data=self.run_program(source(),random='false',control='on')
        self.assertTrue(data['controllerEnabled'])
        self.assertIn('controller "assistant"',data['generatedSource'])

    def test_comparison_uses_identical_random_demand(self):
        data=self.run_program(control='compare')
        self.assertEqual(data['comparison']['baseline']['passengers'],data['summary']['passengers'])
        self.assertEqual(data['comparison']['controlled']['passengers'],data['summary']['passengers'])
