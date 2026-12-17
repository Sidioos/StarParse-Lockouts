import tomllib, os, sys
BARAS = sys.argv[1]
OUT = sys.argv[2]
OPS = [
  (833571547775670, 'eternity_vault.toml'),
  (833571547775669, 'karaggas_palace.toml'),
  (833571547775688, 'explosive_conflict.toml'),
  (137438992720, 'terror_from_beyond.toml'),
  (137438993037, 'scum_and_villainy.toml'),
  (137438993402, 'the_dread_fortress.toml'),
  (137438993410, 'the_dread_palace.toml'),
  (3367421863788544, 'the_ravagers.toml'),
  (3367426158755840, 'temple_of_sacrifice.toml'),
  (833571547775765, 'gods_from_the_machine.toml'),
  (833571547775792, 'dxun.toml'),
  (833571547775799, 'r4_anomaly.toml'),
  (945872057669684, 'children_of_nul.toml'),
]
def resolve_selector(boss, sel):
    """return set of ids for a selector list"""
    byname = {}
    for e in boss.get('entities', []):
        if e.get('name'):
            byname.setdefault(e['name'].lower(), set()).update(e.get('ids', []))
    out = set()
    if sel is None:
        return out
    if isinstance(sel, (int, str)):
        sel = [sel]
    if isinstance(sel, dict):
        sel = sel.get('selector', [])
    for item in sel:
        if isinstance(item, int):
            if item: out.add(item)
        elif isinstance(item, str):
            if item.lstrip('-').isdigit():
                v = int(item)
                if v: out.add(v)
            else:
                ids = byname.get(item.lower())
                if ids: out.update(ids)
    return out

def flatten_conditions(cond):
    if cond is None: return []
    if isinstance(cond, list): return cond
    if cond.get('type') == 'any_of':
        res = []
        for c in cond.get('conditions', []): res.extend(flatten_conditions(c))
        return res
    return [cond]

def simple_trigger(boss, c):
    t = c.get('type')
    if t == 'entity_death':
        ids = resolve_selector(boss, c.get('selector'))
        return ('entity_death', {'ids': sorted(ids)}) if ids else None
    if t == 'ability_cast':
        ids = [a for a in c.get('abilities', []) if a]
        return ('ability_cast', {'ids': sorted(ids)}) if ids else None
    if t == 'target_set':
        tg = c.get('target', {})
        sel = tg.get('selector') if isinstance(tg, dict) else tg
        ids = resolve_selector(boss, sel)
        return ('target_set', {'ids': sorted(ids)}) if ids else None
    if t == 'npc_appears':
        ids = resolve_selector(boss, c.get('selector'))
        return ('npc_appears', {'ids': sorted(ids)}) if ids else None
    if t == 'effect_removed':
        ids = [e for e in c.get('effects', []) if e]
        return ('effect_removed', {'ids': sorted(ids)}) if ids else None
    if t == 'boss_hp_below':
        ids = resolve_selector(boss, c.get('selector'))
        hp = c.get('hp_percent')
        return ('boss_hp_below', {'hp': hp, 'ids': sorted(ids)}) if ids and hp is not None else None
    if t == 'damage_taken':
        ids = [a for a in c.get('abilities', []) if a]
        return ('ability', {'ids': sorted(ids)}) if ids else None
    if t == 'combat_end':
        return None
    return None

ops = {}
for area_id, fn in OPS:
    d = tomllib.load(open(os.path.join(BARAS, 'core/definitions/encounters/operations', fn), 'rb'))
    a = d.get('area', {})
    name = a.get('name', fn[:-5])
    # sanity id
    aid = a.get('id') or a.get('area_id')
    if aid and int(aid) != area_id:
        print('WARN area id mismatch', fn, aid, area_id, file=sys.stderr)
    ops[area_id] = (name, d)

with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
    for area_id, fn in OPS:
        name, d = ops[area_id]
        f.write(f'O\t{area_id}\t{name}\n')
        idx = 0
        for b in d.get('boss', []):
            if b.get('is_optional_boss'):
                continue
            name_b = b.get('name') or b.get('id') or f'Boss {idx+1}'
            diffs = b.get('difficulties')
            if not diffs:
                tiers = ['story','veteran','master']
            else:
                tiers = []
                for k in diffs:
                    t = str(k).lower()
                    if t not in tiers: tiers.append(t)
            final = '1' if b.get('is_final_boss') else '0'
            f.write(f'B\t{area_id}\t{idx}\t{name_b}\t{final}\t{",".join(tiers)}\n')
            # kill target groups
            for e in b.get('entities', []):
                if e.get('is_kill_target') and e.get('ids'):
                    ids = ','.join(str(x) for x in e['ids'])
                    f.write(f'K\t{area_id}\t{idx}\t{e.get("name","")}\t{ids}\n')
            # victory trigger conditions
            vt = b.get('victory_trigger')
            conds = flatten_conditions(vt)
            wrote = 0
            for c in conds:
                st = simple_trigger(b, c)
                if not st: continue
                typ, params = st
                p = '|'.join(f'{k}={",".join(str(x) for x in v) if isinstance(v, list) else v}' for k, v in params.items())
                f.write(f'T\t{area_id}\t{idx}\t{typ}\t{p}\n')
                wrote += 1
            # If boss has no kill target and no trigger, note
            has_k = any(e.get('is_kill_target') and e.get('ids') for e in b.get('entities', []))
            if not has_k and wrote == 0:
                print('WARN no kill detection', fn, name_b, file=sys.stderr)
            idx += 1
