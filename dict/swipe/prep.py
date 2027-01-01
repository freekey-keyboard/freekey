"""Turns swipes of volunteers into traces for train.py.
   prep.py swipes.jsonl out.npz
The swipes: https://huggingface.co/datasets/futo-org/swipe.futo.org (MIT). Each trace is resampled as TouchModel.trace does,
in keys from the middle of q; its letters are those of the word, a double one once."""
import json, re, sys
import numpy as np

CAP = 100

def trace(points):
    """TouchModel.trace: evenly spaced points, at most 121."""
    d = [((points[i][0] - points[i - 1][0]) ** 2 + (points[i][1] - points[i - 1][1]) ** 2) ** .5 for i in range(1, len(points))]
    length = sum(d)
    n = int(max(2, min(120, length / 0.25)))
    out = [points[0]] + [None] * (n - 1) + [points[-1]]
    done, at, last = 0.0, 1, points[0]
    for i in range(1, len(points)):
        p = points[i]
        for at in range(at, n + 1):
            if at >= n or at * length / n > done + d[i - 1]: break
            u = (at * length / n - done) / d[i - 1]
            out[at] = (last[0] + (p[0] - last[0]) * u, last[1] + (p[1] - last[1]) * u)
        done += d[i - 1]
        last = p
    for k in range(1, n):
        if out[k] is None: out[k] = out[n]  # rounding
    return out


def main(src, dst):
    xs, ys = [], []
    for line in open(src):
        try: r = json.loads(line)
        except ValueError: continue  # the last line of a part is cut
        word = r["word"].strip(".,;:!?\"()").lower()
        if not (r["orientation"].startswith("portrait") and r["distance"] < 100000 and not r["potentially_invalid_sentence"] and re.fullmatch("[a-z]{2,}", word)): continue
        pts = [(p["x"] * 10 - .505, p["y"] * 3 - .5) for p in r["data"]]
        pts = [p for i, p in enumerate(pts) if i == 0 or p != pts[i - 1]]
        if len(pts) < 2: continue
        xs.append(np.array(trace(pts), dtype=np.float32))
        ys.append(np.frombuffer(re.sub(r"(.)\1+", r"\1", word).encode(), dtype=np.uint8) - ord('a') + 1)
    seen, keep = {}, []
    for i in np.random.default_rng(1).permutation(len(ys)): # at most CAP of each word: else "the" teaches more than the letters
        seen[ys[i].tobytes()] = seen.get(ys[i].tobytes(), 0) + 1
        if seen[ys[i].tobytes()] <= CAP: keep.append(i)
    xs = [xs[i] for i in sorted(keep)]; ys = [ys[i] for i in sorted(keep)]
    lens = np.array([len(x) for x in xs]); tl = np.array([len(y) for y in ys])
    np.savez(dst, x=np.concatenate(xs), lens=lens, y=np.concatenate(ys), tl=tl)
    print(len(xs), "traces,", lens.mean(), "points on average")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
