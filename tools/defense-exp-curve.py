#!/usr/bin/env python3
"""Simulate Defense EXP for a 9-member party against module.json packs.

Reads stock NPC XML acquire_exp and experience.xml (Interlude; note lv 80 threshold).
Applies DefenseExpRate × DefenseExpWavePercent[wave] / 100 per kill (same as ArenaDefense).
Prints per-wave player level vs mob levels, including mini-boss / final boss waves.
"""
from __future__ import annotations

import json
import math
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
NPC_DIR = ROOT / "core/dist/game/data/stats/npcs"
EXP_XML = ROOT / "core/dist/game/data/stats/players/experience.xml"
MODULE = ROOT / "modules/arena/module.json"


def load_npcs() -> dict[int, dict]:
    out: dict[int, dict] = {}
    for f in sorted(NPC_DIR.glob("*.xml")):
        tree = ET.parse(f)
        for n in tree.getroot().iter("npc"):
            nid = int(n.get("id"))
            ntype = n.get("type")
            level = int(n.get("level") or 0)
            name = n.get("name") or ""
            acq = n.find("acquire")
            exp = int(float(acq.get("exp"))) if acq is not None and acq.get("exp") else 0
            hp4408 = None
            for sk in n.findall("./skillList/skill"):
                if sk.get("id") == "4408":
                    hp4408 = int(sk.get("level"))
            out[nid] = {
                "id": nid,
                "type": ntype,
                "level": level,
                "name": name,
                "exp": exp,
                "hp4408": hp4408,
            }
    return out


def load_exp_table() -> dict[int, int]:
    return {
        int(e.get("level")): int(e.get("tolevel"))
        for e in ET.parse(EXP_XML).getroot().findall("experience")
    }


def level_of(exp: int, table: dict[int, int]) -> int:
    lvl = 1
    for L in range(1, 81):
        if exp >= table[L]:
            lvl = L
        else:
            break
    return lvl


def parse_list(default: str) -> list[int]:
    return [int(x) for x in re.split(r"[,; ]+", default.strip()) if x]


def mob_count(wave: int, base: int, step: int, players: int, step_pct: int, cap: int) -> int:
    """Mirrors DefenseRules.mobCount."""
    solo = min(cap, base + (max(1, wave) - 1) * max(0, step))
    scaled = solo * (1.0 + (step_pct / 100.0) * max(0, players - 1))
    return min(cap, int(math.ceil(scaled)))


def wave_percent(wave: int, percents: list[int]) -> int:
    """Mirrors DefenseProgress.wavePercent (1-based wave)."""
    if not percents or wave < 1:
        return 100
    idx = wave - 1
    if idx >= len(percents):
        return 100
    p = percents[idx]
    return 100 if p <= 0 else p


def effective_rate(rate: int, percent: int) -> int:
    """Mirrors DefenseProgress.effectiveRate."""
    if rate <= 0 or percent <= 0:
        return 0
    return (rate * percent) // 100


def main() -> None:
    npcs = load_npcs()
    exp_to = load_exp_table()
    cfg = json.loads(MODULE.read_text(encoding="utf-8"))["config"]
    rate = int(cfg["DefenseExpRate"]["default"])
    wave_pcts = parse_list(cfg.get("DefenseExpWavePercent", {}).get("default", ""))
    waves = int(cfg["DefenseWaves"]["default"])
    players = 9
    base_mobs = int(cfg["DefenseBaseMobs"]["default"])
    mobs_step = int(cfg["DefenseMobsStep"]["default"])
    step_pct = int(cfg["DefensePlayersStepPercent"]["default"])
    max_mobs = int(cfg["DefenseMaxMobs"]["default"])
    runner_from = int(cfg["DefenseRunnerFrom"]["default"])
    runner_pct = int(cfg["DefenseRunnerPercent"]["default"])
    start_level = int(cfg["DefenseStartLevel"]["default"])

    packs = {i: parse_list(cfg[f"DefensePack{i}"]["default"]) for i in range(waves)}
    mini_waves = parse_list(cfg["DefenseMiniWaves"]["default"])
    boss_wave = int(cfg["DefenseBossWave"]["default"])

    # Per-wave mini/boss from DefenseMini{tier} / DefenseBoss{tier} (tier = wave-1 with one pack per wave).
    minis: dict[int, int] = {}
    for w in mini_waves:
        key = f"DefenseMini{w - 1}"
        if key in cfg:
            minis[w] = parse_list(cfg[key]["default"])[0]
        else:
            minis[w] = parse_list(cfg["DefenseMiniBoss"]["default"])[0]
    bosses: dict[int, int] = {}
    boss_key = f"DefenseBoss{boss_wave - 1}"
    if boss_key in cfg:
        bosses[boss_wave] = parse_list(cfg[boss_key]["default"])[0]
    else:
        bosses[boss_wave] = parse_list(cfg["DefenseBoss"]["default"])[0]

    cur = exp_to[start_level]
    print(f"rate={rate} players={players} waves={waves} startLv={start_level}")
    print(f"exp80={exp_to[80]} spawnDelayMs={cfg.get('DefenseSpawnDelayMs', {}).get('default', '?')}")
    print(f"wavePercents={wave_pcts or '[all 100%]'}")
    print(f"miniWaves={mini_waves} bossWave={boss_wave}")
    print(
        f"{'W':>2} {'pct':>4} {'eff':>5} {'p0':>3} {'p1':>3} "
        f"{'mavg':>5} {'rng':>7} {'g0':>5} {'g1':>5}  note"
    )
    for wave in range(1, waves + 1):
        pack = packs[wave - 1]
        special: list[int] = []
        if wave in minis:
            special.append(minis[wave])
        if wave in bosses:
            special.append(bosses[wave])
        for nid in pack + special:
            if nid not in npcs or npcs[nid]["exp"] <= 0 or npcs[nid]["type"] != "Monster":
                raise SystemExit(f"bad npc {nid} on wave {wave}")
            if npcs[nid]["hp4408"] is not None and npcs[nid]["hp4408"] > 10:
                raise SystemExit(f"high 4408 on {nid}")
        count = mob_count(wave, base_mobs, mobs_step, players, step_pct, max_mobs)
        runners = (count * runner_pct) // 100 if wave >= runner_from else 0
        coming: list[int] = []
        if wave in minis:
            coming.append(minis[wave])
        if wave in bosses:
            coming.append(bosses[wave])
        for i in range(count):
            coming.append(pack[i % len(pack)])
        # runners are still pack mobs; count already includes them in body size
        _ = runners
        pct = wave_percent(wave, wave_pcts)
        eff = effective_rate(rate, pct)
        start = level_of(cur, exp_to)
        gain = sum((npcs[nid]["exp"] * eff) // players for nid in coming)
        lvls = [npcs[nid]["level"] for nid in coming]
        mavg = sum(lvls) / len(lvls)
        cur += gain
        end = level_of(cur, exp_to)
        note = []
        if wave in minis:
            m = minis[wave]
            note.append(f"mini {npcs[m]['name']} {npcs[m]['level']}")
        if wave in bosses:
            b = bosses[wave]
            note.append(f"boss {npcs[b]['name']} {npcs[b]['level']}")
        print(
            f"{wave:2d} {pct:4d} {eff:5d} {start:3d} {end:3d} {mavg:5.1f} "
            f"{min(lvls)}-{max(lvls):<3d} "
            f"{start - mavg:5.1f} {end - mavg:5.1f}  {' '.join(note)}"
        )
    print(f"final level {level_of(cur, exp_to)} exp {cur} (need {exp_to[80]} for lv 80)")


if __name__ == "__main__":
    main()
