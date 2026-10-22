#!/usr/bin/env python3
"""Read-only environment inventory and monitoring of one explicitly chosen run log."""
import argparse
import json
import re
import shutil
import subprocess
import time
from pathlib import Path

DEFAULT_DATA = Path.home() / 'Library/Application Support/WarcraftRumbleBot'
SETTLEMENT = re.compile(r'结算：(\d+) 场，胜 (\d+)，负 (\d+)，结果未知 (\d+)')


def run(command):
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=8)
        return {'exit_code': result.returncode, 'output': (result.stdout + result.stderr).strip()}
    except (OSError, subprocess.TimeoutExpired) as error:
        return {'exit_code': None, 'output': str(error)}


def inspect_environment(data, adb):
    config_file = data / 'native-config.json'
    config = json.loads(config_file.read_text()) if config_file.exists() else {}
    adb = adb or config.get('adbPath') or shutil.which('adb') or '/Applications/BlueStacks.app/Contents/MacOS/hd-adb'
    logs = sorted((data / 'log').glob('native-*.log'), key=lambda p: p.stat().st_mtime, reverse=True)
    return {
        'helper_installed': Path('/Applications/魔兽大作战小助手.app').exists(),
        'emulator_installed': Path('/Applications/BlueStacks.app').exists(),
        'processes': run(['pgrep', '-fl', 'RumbleNative|BlueStacks|HD-Player']),
        'config_file': str(config_file),
        'configuration': {key: config.get(key) for key in ('mode', 'controlMethod', 'adbPath', 'serial', 'port', 'scheduled')},
        'adb': adb,
        'devices': run([adb, 'devices', '-l']),
        'recent_logs': [{'path': str(p), 'size': p.stat().st_size} for p in logs[:5]],
        'note': 'Process presence does not prove helper running; inspect its UI. No app launched or configuration changed.'
    }


def read_run(path):
    text = path.read_text(errors='replace')
    matches = list(SETTLEMENT.finditer(text))
    latest = matches[-1] if matches else None
    return {'log': str(path), 'total': int(latest[1]) if latest else 0,
            'wins': int(latest[2]) if latest else 0,
            'losses': int(latest[3]) if latest else 0,
            'unknown': int(latest[4]) if latest else 0,
            'deployment_commands': text.count('已发送部署：'),
            'tail': text.splitlines()[-8:],
            'note': 'Deployment commands are not confirmed deployments or per-unit counts. Activity progress is verified in game.'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    inspect = sub.add_parser('inspect')
    inspect.add_argument('--data', type=Path, default=DEFAULT_DATA)
    inspect.add_argument('--adb')
    status = sub.add_parser('status')
    status.add_argument('log', type=Path)
    wait = sub.add_parser('wait-settlement')
    wait.add_argument('log', type=Path)
    wait.add_argument('--after-total', type=int, required=True)
    wait.add_argument('--timeout', type=float, default=45)
    wait.add_argument('--interval', type=float, default=0.5)
    args = parser.parse_args()
    try:
        if args.command == 'inspect':
            result = inspect_environment(args.data, args.adb)
        elif args.command == 'status':
            result = read_run(args.log)
        else:
            if not (0 < args.timeout <= 60 and 0.1 <= args.interval <= 5 and args.after_total >= 0):
                parser.error('timeout must be 0..60 seconds, interval 0.1..5, after-total >= 0')
            deadline = time.monotonic() + args.timeout
            while True:
                result = read_run(args.log)
                if result['total'] < args.after_total:
                    parser.error('log counter reset; inspect UI and select the correct run log')
                result['new_settlement'] = result['total'] > args.after_total
                if result['new_settlement'] or time.monotonic() >= deadline:
                    break
                time.sleep(min(args.interval, max(0, deadline - time.monotonic())))
        print(json.dumps(result, ensure_ascii=False, indent=2))
    except (OSError, ValueError) as error:
        parser.exit(2, str(error) + '\n')


if __name__ == '__main__':
    main()
