#!/usr/bin/env python3
"""Offline CLI contract smoke tests. Build with ./rumble help first."""
import fcntl
import json
from pathlib import Path
import subprocess
import tempfile
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
BIN = ROOT / 'native/.build/release/rumble'

class CLIContract(unittest.TestCase):
    def call(self, *args):
        result = subprocess.run([str(BIN), *args], cwd=ROOT, capture_output=True, text=True, timeout=30)
        return result, [json.loads(line) for line in result.stdout.splitlines()]

    def test_invalid_arguments(self):
        for args in [('run', '--battles', '0'), ('run', '--timeout', 'nan'),
                     ('back', '--wins', '2'), ('tap', '--mystery', '1'), ('run', '--mode', 'invalid')]:
            with self.subTest(args=args):
                result, lines = self.call(*args)
                self.assertEqual(result.returncode, 1)
                self.assertEqual(lines[-1]['type'], 'error')
                self.assertEqual(lines[-1]['schemaVersion'], 1)

    def test_offline_observation(self):
        with tempfile.TemporaryDirectory() as folder:
            result, lines = self.call('observe', '--image', 'native/Tests/Fixtures/arclight-map.png', '--output', folder+'/screen.png')
            self.assertEqual(result.returncode, 0, result.stdout)
            record = lines[-1]
            self.assertEqual(record['coordinateSpace'], 'original_pixels_top_left')
            self.assertTrue(record['tokens'])
            self.assertTrue(Path(record['screenshot']).exists())

    def test_run_deadline_releases_device_lock(self):
        with tempfile.TemporaryDirectory() as folder:
            adb = Path(folder)/'adb'
            # A fake device makes cancellation testable without starting a game.
            adb.write_text('#!'+sys.executable+'\n'+
                "import sys, time\n"
                "args = sys.argv[1:]\n"
                "if args == ['devices']: print('List of devices attached\\nfake\\tdevice')\n"
                "elif 'get-state' in args: print('device')\n"
                "elif 'dumpsys' in args: print('mCurrentFocus com.blizzard.arc')\n"
                "elif 'screencap' in args: time.sleep(5)\n")
            adb.chmod(0o755)
            result, lines = self.call('run', '--adb', str(adb), '--data-dir', folder,
                                      '--mode', 'pve', '--timeout', '0.5')
            self.assertEqual(result.returncode, 130, result.stdout+result.stderr)
            self.assertEqual(lines[-1]['type'], 'stopped')
            with open(Path(folder)/'native-engine.lock') as lock:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)

    def test_manual_input_respects_engine_lock(self):
        with tempfile.TemporaryDirectory() as folder:
            with open(Path(folder)/'native-engine.lock', 'w') as lock:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                result, lines = self.call('back', '--data-dir', folder)
                self.assertEqual(result.returncode, 1)
                self.assertIn('引擎运行中', lines[-1]['message'])

if __name__ == '__main__':
    unittest.main()
