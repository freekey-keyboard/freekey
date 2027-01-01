#!/usr/bin/env python3
"""Chooses the words of a language model. Usage: vocab.py language.json tokens.tsv hunspell-dictionaries > vocab.tsv
Words the spell checker accepts, frequent ones it does not know (names, slang), and elided or contracted forms (d'accord, don't).
Misspelt accents (cafe, cafè, cafe' for café) are counted as the right word. What is special of a language is in its JSON file:
  min_known, min_unknown, min_compound  occurrences needed by words the spell checker knows, does not know, and by compounds
  one_letter, drop                      words of one letter; words to leave out
  truncated, elided                     words that end with an apostrophe; beginnings that lose a vowel before another word and are not found by counting:
                                        they are also words (un, buon), or often something else (s, t)
  contractions, sure                    endings after an apostrophe; those of them that make a word only when the spell checker knows it
  aliases, final_accents                misspellings; whether an apostrophe is often typed for an accent on the last letter"""
import json
import subprocess
import sys
import unicodedata

rules, path, dic = sys.argv[1:]
L = json.load(open(rules, encoding="utf-8"))
count, cap, shouted = {}, {}, set()                          # shouted: mostly all in capitals
for line in open(path, encoding="utf-8"):
    w, c, caps, inner, upper = line.rstrip("\n").split("\t")
    if "''" in w: continue
    count[w] = int(c)
    cap[w] = int(inner) >= 5 and int(upper) > .7 * int(inner)
    if int(caps) > .8 * int(c): shouted.add(w)


def fold(w): return "".join(c for c in unicodedata.normalize("NFD", w) if not unicodedata.combining(c))


def shape(w): return w.replace("l", "i")


def rejected(words):
    r = subprocess.run(["hunspell", "-i", "utf-8", "-d", dic, "-l"], input="\n".join(words), capture_output=True, text=True, check=True)
    return set(r.stdout.split())


plain = {w for w in count if w.isalpha() and (len(w) > 1 or w in L["one_letter"])}
known = {}                                                   # word -> the capitals it needs: do, Paris, O'Brien, TV
for form in str.lower, str.capitalize, str.title, str.upper:
    ask = [w for w in count if w not in known and (form is not str.upper or w in shouted)]
    bad = rejected([form(w) for w in ask])
    known.update((w, form) for w in ask if form(w) not in bad)
valid = {w for w in plain if w in known and count[w] >= L["min_known"]} - set(L["drop"])
byfold = {}                                                  # letters without accents -> the most frequent valid word that has them
for w in count:
    f = fold(w)
    if w in valid and w != f and (f not in byfold or count[byfold[f]] < count[w]): byfold[f] = w

byshape = {shape(w): w for w in sorted(known, key=count.get)}  # subtitles are often scanned, and l is taken for i: "aii", "i'ii"
misread = {w: byshape[shape(w)] for w in count if w not in known and count.get(byshape.get(shape(w)), 0) > 50 * count[w]}

elided, joined, after = set(L["elided"]), {}, {}              # joined: uses before an apostrophe; after: of these, before a vowel
if elided:
    for w in count:
        a, _, b = w.rpartition("'")
        if b: joined[a] = joined.get(a, 0) + count[w]
        if b in valid and fold(b)[0] in "aeiouh": after[a] = after.get(a, 0) + count[w]
    for a, n in after.items():                               # "quand'era": "quando" is a word, "quand" is not
        if n >= max(L["min_compound"], .9 * joined[a], count.get(a, 0)) and any(a + v in valid for v in "aeiou"): elided.add(a)

total, alias = {}, {}


def add(word, raw):
    total[word] = total.get(word, 0) + count[raw]
    if word != raw: alias[raw] = word


rest = []
for w in count:
    if w in valid: add(w, w)
    elif w in misread: continue
    elif w.isalpha():
        if fold(w) in byfold: add(byfold[fold(w)], w)
        elif fold(w) in valid and w != fold(w): add(fold(w), w)
        elif w in plain and count[w] >= L["min_unknown"]:
            valid.add(w)
            add(w, w)
    else: rest.append(w)
for w in rest:
    a, _, b = w.rpartition("'")
    if w in L["truncated"]: add(w, w)
    elif w in L["aliases"]: add(L["aliases"][w], w)
    elif not b:                                              # quotes, or an accent typed as an apostrophe
        if a in elided and count[w] >= L["min_compound"]: add(w, w)
        elif L["final_accents"] and a in byfold: add(byfold[a], w)
        elif a in valid: add(a, w)
    elif count[w] >= L["min_compound"]:
        right = alias.get(b, b)
        if a in elided and right in total: add(a + "'" + right, w)
        elif b in L["contractions"]:                         # "isn" is not a word, "isn't" is; "coudn't" is not
            if w in known and len(a) > 1 or a in total and b not in L["sure"]: add(w, w)
        elif L["contractions"] and (w in known or count[w] >= L["min_unknown"]): add(w, w)  # o'clock, c'mon
for w, right in misread.items():
    if right in total: add(right, w)

if L["contractions"]:
    for w in list(total):                                    # dont, im: only if they are not words of their own, nor names in the plural
        k = w.replace("'", "")
        if k != w and k not in known and total.get(k, total[w]) < total[w]:
            total[w] += total.pop(k)
            alias[k] = w


def display(w):
    """The word with its capitals: Paris's, d'Italia, O'Brien, TV."""
    head, _, tail = w.rpartition("'")
    if head and tail in L["contractions"]: return display(head) + "'" + tail
    if tail and head in elided: return head + "'" + display(tail)
    if known.get(w) is str.upper: return w.upper()
    return w if not cap.get(w) else w.title() if known.get(w) is str.title else w.capitalize()


out = sorted(total.items(), key=lambda x: -x[1])
for w, c in out: print(display(w), c, sep="\t")
for r, w in alias.items(): print("=", r, display(w), sep="\t")
print(len(out), "words", file=sys.stderr)
