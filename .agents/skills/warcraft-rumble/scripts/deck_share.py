#!/usr/bin/env python3
"""Offline Warcraft Rumble share-code codec. Standard library only; never controls game."""
import argparse
import base64
import binascii
import json
from pathlib import Path
import re
import sys

REF = Path(__file__).resolve().parents[1] / 'references'
IDS = json.loads((REF / 'deck-share-ids.json').read_text())['units']
BY_ID = {u['short_id']: u for u in IDS}
CATALOG = json.loads((REF / 'minis.json').read_text())['units']


def norm(value):
    return re.sub(r'[^\w]', '', value.casefold())


def resolve(value):
    if type(value) is int or (isinstance(value, str) and value.isdecimal()):
        sid = int(value)
        if sid in BY_ID:
            return sid
        raise ValueError(f'Unknown short ID: {sid}')
    if not isinstance(value, str):
        raise ValueError('Mini must have a short_id or name')
    names = {norm(value)}
    for u in CATALOG:
        if norm(value) in {norm(n) for n in [u['name']] + u.get('aliases_zh', [])}:
            names.add(norm(u['name']))
    matches = [u['short_id'] for u in IDS if names & {
        norm(n) for n in [u['name'], u['asset'], u['asset'].removesuffix('_Mini')] + u['aliases_zh']}]
    if len(matches) != 1:
        raise ValueError(f'Unknown or ambiguous mini: {value!r}; use explicit short_id')
    return matches[0]


def entry(raw, role):
    if not isinstance(raw, dict):
        raise ValueError('Each mini must be an object')
    sid = resolve(raw.get('short_id', raw.get('name')))
    if 'short_id' in raw and 'name' in raw and resolve(raw['name']) != sid:
        raise ValueError('short_id and name disagree')
    u = BY_ID[sid]
    if not u['playable'] or u['role'] != role:
        raise ValueError(f'{u["name"]} is not a playable {role}')
    if 'talent_index' not in raw:
        raise ValueError('Explicit talent_index required; do not silently guess a talent')
    talent = raw['talent_index']
    if talent is not None and (type(talent) is not int or talent not in range(3)):
        raise ValueError('talent_index must be null, 0, 1, or 2; zero is an explicit talent')
    return {'short_id': sid, 'name': u['name'], 'talent_index': talent}


def validate(deck):
    if not isinstance(deck, dict) or not isinstance(deck.get('minis'), list) or len(deck['minis']) != 6:
        raise ValueError('Deck needs one leader and exactly six minis in slot order')
    result = {'leader': entry(deck.get('leader'), 'leader'),
              'minis': [entry(u, 'mini') for u in deck['minis']]}
    if len({u['short_id'] for u in result['minis']}) != 6:
        raise ValueError('Duplicate roster minis are not allowed')
    return result


def varint(n):
    out = bytearray()
    while n > 127:
        out.append((n & 127) | 128)
        n >>= 7
    out.append(n)
    return bytes(out)


def read_varint(data, pos):
    value = 0
    for shift in range(0, 35, 7):
        if pos >= len(data):
            raise ValueError('Truncated varint')
        b = data[pos]
        pos += 1
        value |= (b & 127) << shift
        if not b & 128:
            if value > 0xffffffff:
                raise ValueError('uint32 overflow')
            return value, pos
    raise ValueError('Overlong varint')


def mini_bytes(u):
    b = b'\x08' + varint(u['short_id'])
    if u['talent_index'] is not None:
        b += b'\x10' + varint(u['talent_index'])
    return b


def encode(deck):
    deck = validate(deck)
    b = mini_bytes(deck['leader'])
    for u in deck['minis']:
        chunk = mini_bytes(u)
        b += b'\x1a' + varint(len(chunk)) + chunk
    return 'rumblo:' + base64.b64encode(b).decode('ascii')


def parse(data, nested=False):
    result = {}
    minis = []
    pos = 0
    while pos < len(data):
        tag, pos = read_varint(data, pos)
        if tag in (8, 16):
            field = 'short_id' if tag == 8 else 'talent_index'
            if field in result:
                raise ValueError('Duplicate scalar field')
            result[field], pos = read_varint(data, pos)
        elif tag == 26 and not nested:
            length, pos = read_varint(data, pos)
            end = pos + length
            if end > len(data):
                raise ValueError('Truncated mini message')
            minis.append(parse(data[pos:end], True))
            if len(minis) > 6:
                raise ValueError('Too many minis')
            pos = end
        else:
            # Fail closed on protocol changes instead of silently dropping unknown fields.
            raise ValueError(f'Unsupported protobuf tag {tag}')
    if 'short_id' not in result:
        raise ValueError('Missing short_id')
    result.setdefault('talent_index', None)
    return result if nested else {'leader': result, 'minis': minis}


def decode(code):
    code = code.strip()
    if not code.startswith('rumblo:') or len(code) > 4096:
        raise ValueError('Expected a rumblo: share code, max 4096 characters')
    try:
        data = base64.b64decode(code[7:], validate=True)
    except (binascii.Error, ValueError) as e:
        raise ValueError('Invalid standard Base64') from e
    return validate(parse(data))


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    sub = ap.add_subparsers(dest='command', required=True)
    sub.add_parser('decode', help='Decode code (or @text-file) to editable JSON').add_argument('code')
    sub.add_parser('encode', help='Encode roster JSON; - reads stdin').add_argument('json_file')
    verify = sub.add_parser('verify', help='Compare planned JSON against an actual game export')
    verify.add_argument('json_file')
    verify.add_argument('code', help='Code or @text-file')
    args = ap.parse_args()
    try:
        if args.command == 'decode':
            code = Path(args.code[1:]).read_text() if args.code.startswith('@') else args.code
            print(json.dumps(decode(code), ensure_ascii=False, indent=2))
        elif args.command == 'verify':
            planned = validate(json.loads(Path(args.json_file).read_text()))
            code = Path(args.code[1:]).read_text() if args.code.startswith('@') else args.code
            actual = decode(code)
            if actual != planned:
                raise ValueError('Game export differs from planned leader, slot order or talent indices')
            print('MATCH: leader, all six slots and explicit/omitted talent fields')
        else:
            text = sys.stdin.read() if args.json_file == '-' else Path(args.json_file).read_text()
            print(encode(json.loads(text)))
    except (ValueError, OSError, TypeError) as e:
        ap.exit(2, f'Error: {e}\n')


if __name__ == '__main__':
    main()
