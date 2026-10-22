"""Protocol tests, including codes independently exported by the live game."""
import base64
import copy
import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('deck_share', ROOT / 'scripts/deck_share.py')
codec = importlib.util.module_from_spec(spec)
spec.loader.exec_module(codec)
LIVE = 'rumblo:CCEQABoECCcQABoECAgQAhoECDIQABoECEQQAhoECF0QABoECAUQAQ=='
LOW_COST = 'rumblo:CCEQABoECCcQABoECE8QABoECFUQABoECEQQAhoECF0QABoECEcQAA=='
REPORT = 'rumblo:CBAQARoECB4QAhoECAwQABoECE0QAhoECB0QARoECEwQARoECE8QAA=='


def wrap(data):
    return 'rumblo:' + base64.b64encode(data).decode()


class ShareCodeTests(unittest.TestCase):
    def test_live_baseline_fields(self):
        d = codec.decode(LIVE)
        self.assertEqual(d['leader']['short_id'], 33)
        self.assertEqual([(u['short_id'], u['talent_index']) for u in d['minis']],
                         [(39, 0), (8, 2), (50, 0), (68, 2), (93, 0), (5, 1)])

    def test_known_codes_round_trip(self):
        for code in (LIVE, LOW_COST, REPORT):
            self.assertEqual(codec.encode(codec.decode(code)), code)

    def test_preserves_slot_order(self):
        d = codec.decode(LIVE)
        d['minis'][0], d['minis'][1] = d['minis'][1], d['minis'][0]
        self.assertEqual(codec.decode(codec.encode(d)), d)
        self.assertNotEqual(codec.encode(d), LIVE)

    def test_zero_and_omitted_are_distinct(self):
        d = codec.decode(LIVE)
        d['minis'][0]['talent_index'] = None
        self.assertNotEqual(codec.encode(d), LIVE)
        self.assertIsNone(codec.decode(codec.encode(d))['minis'][0]['talent_index'])

    def test_bad_wire_data_rejected(self):
        for b in (b'', b'\x08', b'\x80' * 9, b'\x1a\xff\x01', b'\x08\xff\xff\xff\xff\x7f',
                  b'\x00', b'\x08\x21\x08\x21', b'\x08\x21\x1a\x02\x10\x00'):
            with self.subTest(data=b), self.assertRaises(ValueError):
                codec.decode(wrap(b))

    def test_bad_base64_and_prefix(self):
        for code in ('bad:' + LIVE, 'rumblo:!!!!', 'rumblo:CA', LIVE + '\n!'):
            with self.subTest(code=code), self.assertRaises(ValueError):
                codec.decode(code)

    def test_invalid_rosters(self):
        base = codec.decode(LIVE)
        cases = []
        d = copy.deepcopy(base); d['minis'].pop(); cases.append(d)
        d = copy.deepcopy(base); d['minis'].append(d['minis'][0]); cases.append(d)
        d = copy.deepcopy(base); d['minis'][1] = d['minis'][0]; cases.append(d)
        d = copy.deepcopy(base); d['leader']['short_id'] = 39; d['leader'].pop('name'); cases.append(d)
        for sid in (62, 92, 96, 97, 33):
            d = copy.deepcopy(base); d['minis'][0] = {'short_id': sid, 'talent_index': 0}; cases.append(d)
        for talent in (-1, 3, True, '0'):
            d = copy.deepcopy(base); d['minis'][0]['talent_index'] = talent; cases.append(d)
        d = copy.deepcopy(base); d['minis'][0].pop('talent_index'); cases.append(d)
        d = copy.deepcopy(base); d['minis'][0]['name'] = 'Vultures'; cases.append(d)
        for d in cases:
            with self.subTest(deck=d), self.assertRaises(ValueError):
                codec.encode(d)

    def test_names_and_catalog_aliases(self):
        self.assertEqual(codec.resolve('Fire Elemental'), 39)
        self.assertEqual(codec.resolve('\u5357\u74dc\u5c04\u624b'), 68)
        self.assertEqual(codec.resolve('\u5c0f\u8718\u86db'), 79)
        self.assertEqual(codec.resolve('\u79c3\u9e6b'), 85)
        with self.assertRaises(ValueError):
            codec.resolve('unknown mini')


if __name__ == '__main__':
    unittest.main()
