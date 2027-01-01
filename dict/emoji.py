#!/usr/bin/env python3
"""Writes the list of the emoji panel. Usage: emoji.py emoji-test.txt license.txt [annotations.xml...] > app/src/main/res/raw/emoji.txt
One line per emoji, followed by its skin-tone variants, then the names it is searched by: a tab, its spoken name in each language,
a tab, the keywords, all separated by "|". An empty line before each group. The licence must go with the data.
The names come from the CLDR annotations (common/annotations and common/annotationsDerived), under the same licence."""
import re
import sys
import xml.etree.ElementTree as ET

test, licence = (open(path, encoding="utf-8").read() for path in sys.argv[1:3])
spoken, keywords = {}, {}  # emoji without U+FE0F -> its names, in the order of the files
for path in sys.argv[3:]:
    for a in ET.parse(path).iter("annotation"):
        names = [a.text.strip()] if a.get("type") == "tts" else [k.strip() for k in a.text.split("|")]
        (spoken if a.get("type") == "tts" else keywords).setdefault(a.get("cp"), []).extend(names)

version = re.search(r"^# Version: ([\d.]+)$", test, re.M)[1]
print(f"# Made by dict/emoji.py from the Unicode emoji-test.txt {version} and the CLDR annotations\n#")
for line in licence.strip().splitlines(): print(f"# {line}".rstrip())

for group in test.split("\n# group: ")[1:]:
    emoji = {}                                               # name without skin tones -> the emoji and its variants
    for codes, name in re.findall(r"^([0-9A-F ]+?) *; fully-qualified +# \S+ E[\d.]+ (.+)$", group, re.M):
        base, _, details = name.partition(": ")
        # "kiss: person, person, light skin tone, dark skin tone" is a variant of "kiss"
        details = [d for d in details.split(", ") if d not in ("", "person") and not d.endswith("skin tone")]
        plain = ": ".join([base] + ([", ".join(details)] if details else []))
        assert plain in emoji or plain == name, name         # the one without skin tones comes first
        emoji.setdefault(plain, []).append("".join(chr(int(c, 16)) for c in codes.split()))
    if not emoji: continue
    print()
    for variants in emoji.values():
        cp = variants[0].replace("\ufe0f", "")
        said = list(dict.fromkeys(n.lower() for n in spoken.get(cp, [])))  # once each, in order
        rest = [k for k in dict.fromkeys(n.lower() for n in keywords.get(cp, [])) if k not in said]
        print(" ".join(variants) + (f"\t{'|'.join(said)}\t{'|'.join(rest)}" if said else ""))
