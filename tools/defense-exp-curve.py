#!/usr/bin/env python3
"""Simulate Defense EXP for a 9-member party (DefenseExpRate=800) against module.json packs.

Reads stock NPC XML acquire_exp and experience.xml. Prints per-wave player level vs mob levels.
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


def main() -> None:
    npcs = load_npcs()
    exp_to = load_exp_table()
    cfg = json.loads(MODULE.read_text(encoding="utf-8"))["config"]
    rate = int(cfg["DefenseExpRate"]["default"])
    players = 9
    packs = {i: parse_list(cfg[f"DefensePack{i}"]["default"]) for i in range(15)}
    minis = {
        4: parse_list(cfg["DefenseMini3"]["default"])[0],
        8: parse_list(cfg["DefenseMini7"]["default"])[0],
        14: parse_list(cfg["DefenseMini13"]["default"])[0],
    }
    bosses = {15: parse_list(cfg["DefenseBoss14"]["default"])[0]}
    cur = exp_to[20]
    print(f"rate={rate} players={players}")
    print(f"{'W':>2} {'p0':>3} {'p1':>3} {'mavg':>5} {'rng':>7} {'g0':>5} {'g1':>5}")
    for wave in range(1, 16):
        pack = packs[wave - 1]
        for nid in pack + ([minis[wave]] if wave in minis else []) + ([bosses[wave]] if wave in bosses else []):
            if nid not in npcs or npcs[nid]["exp"] <= 0 or npcs[nid]["type"] != "Monster":
                raise SystemExit(f"bad npc {nid} on wave {wave}")
            if npcs[nid]["hp4408"] is not None and npcs[nid]["hp4408"] > 10:
                raise SystemExit(f"high 4408 on {nid}")
        count = min(40, int(math.ceil(min(40, 10 + (wave - 1) * 2) * 5.0)))
        runners = (count * 40) // 100 if wave >= 9 else 0
        roster: list[str] = []
        if wave in minis:
            roster.append("MINI")
        if wave in bosses:
            roster.append("BOSS")
        roster.extend(["BODY"] * (count - runners))
        roster.extend(["RUNNER"] * runners)
        coming: list[int] = []
        i = 0
        for slot in roster:
            if slot == "MINI":
                coming.append(minis[wave])
            elif slot == "BOSS":
                coming.append(bosses[wave])
            else:
                coming.append(pack[i % len(pack)])
            i += 1
        start = level_of(cur, exp_to)
        gain = sum((npcs[nid]["exp"] * rate) // players for nid in coming)
        lvls = [npcs[nid]["level"] for nid in coming]
        mavg = sum(lvls) / len(lvls)
        cur += gain
        end = level_of(cur, exp_to)
        print(
            f"{wave:2d} {start:3d} {end:3d} {mavg:5.1f} {min(lvls)}-{max(lvls):<3d} "
            f"{start - mavg:5.1f} {end - mavg:5.1f}"
        )
    print(f"final level {level_of(cur, exp_to)} exp {cur}")


if __name__ == "__main__":
    main()
