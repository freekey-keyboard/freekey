"""Trains the swipe network on traces from prep.py: for each point of a trace, P of each letter or of none (CTC).
   train.py traces.npz out.pt epochs [threads]
Run it again after a stop: it goes on from out.pt. The last 2% of the traces are kept apart to watch the loss."""
import math, os, sys, time
import numpy as np, torch
from torch import nn

H, C = 96, 64  # memory of the network, channels of the first layer


def features(x):
    """Per point: where it is and where it goes, in keys from the middle of q. x: (T, 2)."""
    d = torch.zeros_like(x)
    if len(x) > 2: d[1:-1] = (x[2:] - x[:-2]) * 2
    d[0], d[-1] = (x[1] - x[0]) * 4, (x[-1] - x[-2]) * 4
    return torch.cat([(x - torch.tensor([4.5, 1.0])) / torch.tensor([4.5, 1.0]), d], 1)


class Net(nn.Module):
    def __init__(s):
        super().__init__()
        s.conv = nn.Conv1d(4, C, 5, padding=2)
        s.gru = nn.GRU(C, H, batch_first=True, bidirectional=True)
        s.out = nn.Linear(2 * H, 27)  # 0: no letter

    def forward(s, f, lens):  # f: (B, T, 4)
        h = torch.relu(s.conv(f.transpose(1, 2))).transpose(1, 2)
        h = nn.utils.rnn.pack_padded_sequence(h, lens, batch_first=True, enforce_sorted=False)
        h, _ = s.gru(h)
        h, _ = nn.utils.rnn.pad_packed_sequence(h, batch_first=True)
        return torch.log_softmax(s.out(h), -1)


def augment(x, r):
    """Another hand: a little bigger or smaller, off to a side, at a slant."""
    a = r.normal(0, .05)
    m = np.array([[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]]) * r.uniform(.9, 1.1, 2)
    return (x - x.mean(0)) @ m.T.astype(np.float32) + x.mean(0) + r.normal(0, .15, 2).astype(np.float32)


def main(src, out, epochs, threads=4):
    torch.set_num_threads(threads)
    d = np.load(src)
    xs = np.split(d["x"], np.cumsum(d["lens"])[:-1]); ys = np.split(d["y"], np.cumsum(d["tl"])[:-1])
    n = len(xs); keep = n - n // 50
    model = Net(); opt = torch.optim.Adam(model.parameters(), lr=2e-3)
    ctc = nn.CTCLoss(zero_infinity=True)
    epoch = 0
    if os.path.exists(out):
        c = torch.load(out); model.load_state_dict(c["model"]); opt.load_state_dict(c["opt"]); epoch = c["epoch"]
    r = np.random.default_rng(epoch)
    B = 64
    total = epochs * (keep // B)

    def run(idx, train):
        f = [features(torch.from_numpy(augment(xs[i], r) if train else xs[i])) for i in idx]
        lens = torch.tensor([len(x) for x in f])
        lp = model(nn.utils.rnn.pad_sequence(f, batch_first=True), lens)
        y = [torch.from_numpy(ys[i].astype(np.int64)) for i in idx]
        return ctc(lp.transpose(0, 1), torch.cat(y), lens, torch.tensor([len(t) for t in y]))

    def val():
        model.eval()
        with torch.no_grad(): l = sum(run(range(i, min(n, i + 256)), False).item() for i in range(keep, n, 256)) / len(range(keep, n, 256))
        model.train()
        return l

    while epoch < epochs:
        order = r.permutation(keep); t0 = time.time(); last = 0
        for b in range(keep // B):
            step = epoch * (keep // B) + b
            for g in opt.param_groups: g["lr"] = 2e-3 * (0.05 + 0.95 * 0.5 * (1 + math.cos(math.pi * step / total)))
            loss = run(order[b * B:(b + 1) * B], True)
            opt.zero_grad(set_to_none=True); loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.0); opt.step()
            last = 0.98 * last + 0.02 * loss.item() if b else loss.item()
            if b % 500 == 0: print(f"epoch {epoch} batch {b}/{keep // B} loss {last:.3f} {time.time() - t0:.0f}s", flush=True)
        epoch += 1
        print(f"epoch {epoch} val loss {val():.3f}", flush=True)
        torch.save({"model": model.state_dict(), "opt": opt.state_dict(), "epoch": epoch}, out + ".tmp")
        os.replace(out + ".tmp", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]) if len(sys.argv) > 4 else 4)
