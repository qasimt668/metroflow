import csv
import io
import os
import pathlib
import shutil
import subprocess
import tempfile
import unittest

ROOT=pathlib.Path(__file__).resolve().parents[1]
JAVA=str(pathlib.Path(os.environ['JAVA_HOME'])/'bin/java') if 'JAVA_HOME' in os.environ else ('/workspace/toolchains/jdk-21/bin/java' if pathlib.Path('/workspace/toolchains/jdk-21/bin/java').exists() else shutil.which('java'))

def source(definitions='', setup='', declarations='', demand='demand d from A to B group_size 10 at 07:00', events='', station=''):
    return f'''{definitions}
network "test" {{
station A {station}
station B
route R: A -> B travel 1 minutes
vehicle plain on R capacity 10
{declarations}
setup {{ {setup} }}
{demand}
}}
{events}
run scenario "test" from 07:00 to 07:30
'''

class CliCase(unittest.TestCase):
    def invoke(self, text, mode='run'):
        with tempfile.TemporaryDirectory() as directory:
            path=pathlib.Path(directory);(path/'input.metro').write_text(text)
            command=[JAVA,'-ea','-cp',str(ROOT/'build/classes'),'metroflow.Main',mode,str(path/'input.metro')]
            if mode=='run':
                for name,flag in [('report','--csv'),('stations','--stations-csv'),('timeline','--timeline-csv')]:command += [flag,str(path/f'{name}.csv')]
            result=subprocess.run(command,capture_output=True,text=True,timeout=20)
            data={}
            if result.returncode==0 and mode=='run':
                for name in ('report','stations','timeline'):data[name]=list(csv.DictReader(io.StringIO((path/f'{name}.csv').read_text())))
                report=data['report'][0]
                self.assertEqual(int(report['completed'])+int(report['unserved']),int(report['passengers']))
                for row in data['timeline']:
                    self.assertEqual(int(row['occupancy']),sum(int(row[k]) for k in ('waiting','transferring','boarding','exiting')))
                    self.assertTrue(all(int(row[k])>=0 for k in ('occupancy','outside','active_berths')))
            return result,data
    def ok(self,text,mode='run'):
        result,data=self.invoke(text,mode);self.assertEqual(result.returncode,0,result.stderr);return result.stdout,data
    def bad(self,text,message):
        result,_=self.invoke(text,'check');self.assertEqual(result.returncode,1,result.stdout+result.stderr);self.assertIn(message,result.stderr);self.assertRegex(result.stderr,r'input.metro:\d+:\d+:');self.assertNotIn('Exception',result.stderr)
