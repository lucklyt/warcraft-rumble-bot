#!/usr/bin/env python3
"""Offline task-fact lookup; does not connect to or control the game."""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAMILIES = {'联盟':'Alliance','野兽':'Beast','黑石':'Blackrock','部落':'Horde','亡灵':'Undead','塞纳里奥':'Cenarion'}
TYPES = {'主将':'Leader','士兵':'Troop','棋子':'Troop','法术':'Spell'}
TRAITS = {'护甲':'Armored','空投':'Unbound','飞行':'Flying','近战':'Melee','远程':'Ranged','小队':'Squad','坦克':'Tank','循环':'Cycle','元素':'Elemental','治疗':'Healer','抗性':'Resistant','潜行':'Stealth','攻城':'Siege Damage','召唤':'Summoner','狂怒':'Fury'}

def ranking_key(unit):
    tier_rank = {'S': 0, 'A': 1, 'B': 2, 'C': 3, 'D': 4}
    cost = unit['cost_hint']
    return (bool(unit.get('conditional_traits')),
            tier_rank.get(unit.get('pve_tier'), 5),
            cost is None, cost if cost is not None else 0, unit['name'])

def add_tiers(units, snapshot):
    # Method abbreviates this leader's name on its tier list.
    aliases = {'Arthas': 'Arthas Menethil'}
    tiers = {aliases.get(u['name'], u['name']).casefold(): u
             for u in snapshot['units']}
    for unit in units:
        entry = tiers.get(unit['name'].casefold())
        unit['pve_tier'] = entry['tier'] if entry else None
        unit['visual_reference_url'] = entry['url'] if entry else unit['source']

def select(units, family=None, unit_type=None, traits=(), name=None, owned=None):
    results = []
    for u in units:
        if family and family not in u['factions']:
            continue
        if unit_type and unit_type != u['type']:
            continue
        if not set(traits).issubset(u['traits']):
            continue
        names = [u['name'], *u.get('aliases_zh', [])]
        if name and not any(name.casefold() in n.casefold() for n in names):
            continue
        if owned is not None and not any(n.casefold() in owned for n in names):
            continue
        results.append(u)
    return sorted(results, key=ranking_key)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--family'); p.add_argument('--type',dest='unit_type')
    p.add_argument('--trait',action='append',default=[])
    p.add_argument('--name'); p.add_argument('--owned',type=Path,help='JSON array of confirmed owned English names or Chinese aliases')
    p.add_argument('--limit',type=int,default=10)
    p.add_argument('--include-observed',action='store_true',help='Include separate account/build-specific UI observations')
    a=p.parse_args(); dataset=json.loads((ROOT/'references/minis.json').read_text())
    units=dataset['units']
    tier_snapshot=json.loads((ROOT/'references/method-pve-tiers.json').read_text())
    add_tiers(units, tier_snapshot)
    share_units = json.loads((ROOT/'references/deck-share-ids.json').read_text())['units']
    share_ids = {u['name'].casefold(): u['short_id'] for u in share_units if u['playable']}
    for u in units:
        u['share_short_id'] = share_ids.get(u['name'].casefold())
    leader_order = json.loads((ROOT/'references/leader-order.json').read_text())['units']
    leader_positions = {u['short_id']: u['position'] for u in leader_order}
    for u in units:
        if u['type'] == 'Leader':
            u['leader_position'] = leader_positions.get(u['share_short_id'])
    family=FAMILIES.get(a.family,a.family); typ=TYPES.get(a.unit_type,a.unit_type)
    traits=[TRAITS.get(t,t) for t in a.trait]
    if family and family not in {f for u in units for f in u['factions']}: p.error('Unknown family')
    if typ and typ not in {'Leader','Troop','Spell'}: p.error('Unknown type')
    if set(traits)-{t for u in units for t in u['traits']}: p.error('Unknown trait; check references/minis.json')
    if a.include_observed:
        overrides=json.loads((ROOT/'references/local-overrides.json').read_text())
        for override in overrides['units']:
            for u in units:
                if u['name']==override['name']:
                    u['traits']=sorted(set(u['traits']+override['additional_traits']))
                    u['cost_hint']=override['cost_hint']; u['account_observation']=override
    owned=None
    if a.owned:
        raw=json.loads(a.owned.read_text())
        if not isinstance(raw,list) or not all(isinstance(n,str) for n in raw): p.error('--owned must contain a JSON array of names')
        owned={n.casefold() for n in raw}
    results=select(units,family,typ,traits,a.name,owned)
    print(json.dumps({'retrieved':dataset['retrieved'],'matched':len(results),'ownership_checked':owned is not None,
                      'ranking_source':tier_snapshot['source'],'ranking_updated':tier_snapshot['page_updated'],
                      'units':results[:max(0,a.limit)]},ensure_ascii=False,indent=2))

if __name__=='__main__': main()
