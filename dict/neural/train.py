"""Trains the word LSTM on the ids written by Prep.java.
   train.py data.u16 out.pt tokens [threads] [bf16]
Each window starts at the start of a sentence with an empty state, as the keyboard does. The last 2M ids are kept apart
to watch the loss. Stops after the given number of tokens; run it again to go on from the checkpoint."""
import math, os, sys, time
import numpy as np, torch
from torch import nn
from common import LM

data, out, budget = sys.argv[1], sys.argv[2], float(sys.argv[3])
torch.set_num_threads(int(sys.argv[4]) if len(sys.argv) > 4 else 8)
bf16 = len(sys.argv) > 5 and sys.argv[5] == 'bf16'
B, T, LR = 72, 32, 2e-3
d = np.memmap(data, dtype='<u2', mode='r')
train_n = len(d) - 2_000_000
rng = np.random.default_rng(1)


def batch(lo, hi, r):
    p = r.integers(lo, hi - T - 65, B)
    w = np.stack([d[i:i + T + 65] for i in p]).astype(np.int64)
    start = np.argmax(w[:, :64] == 0, axis=1)  # 0 when there is none: then from anywhere
    rows = np.arange(B)[:, None]
    x = w[rows, start[:, None] + np.arange(T)]
    y = w[rows, start[:, None] + 1 + np.arange(T)]
    return torch.from_numpy(x), torch.from_numpy(y)


model = LM()
opt = torch.optim.Adam(model.parameters(), lr=LR)
step, seen = 0, 0
if os.path.exists(out):
    c = torch.load(out)
    model.load_state_dict(c['model']); opt.load_state_dict(c['opt']); step, seen = c['step'], c['seen']
    rng = np.random.default_rng(1000 + step)  # new batches, not the ones already seen
total = int(budget / (B * T))
loss_fn = nn.CrossEntropyLoss(ignore_index=1)  # unknown words are never offered


def lr_at(s):
    if s < 500: return LR * s / 500
    return LR * (0.1 + 0.9 * 0.5 * (1 + math.cos(math.pi * min(1, s / total))))


def val():
    model.eval()
    r, tot, n = np.random.default_rng(7), 0.0, 0
    with torch.no_grad(), torch.autocast('cpu', dtype=torch.bfloat16, enabled=bf16):
        for _ in range(100):
            x, y = batch(train_n, len(d), r)
            h, _ = model(x)
            l = loss_fn(model.logits(h).float().view(-1, model.bias.numel()), y.view(-1))
            tot += l.item(); n += 1
    model.train()
    return math.exp(tot / n)


t0, last = time.time(), 0.0
while step < total:
    for g in opt.param_groups: g['lr'] = lr_at(step)
    x, y = batch(0, train_n, rng)
    with torch.autocast('cpu', dtype=torch.bfloat16, enabled=bf16):
        h, _ = model(x)
        logits = model.logits(h)
    loss = loss_fn(logits.float().view(-1, logits.shape[-1]), y.view(-1))
    opt.zero_grad(set_to_none=True)
    loss.backward()
    nn.utils.clip_grad_norm_(model.parameters(), 1.0)
    opt.step()
    step += 1; seen += B * T
    last = 0.98 * last + 0.02 * loss.item() if step > 1 else loss.item()
    if step % 200 == 0:
        print(f'step {step}/{total} tokens {seen/1e6:.1f}M loss {last:.3f} {B*T*200/(time.time()-t0):.0f} tok/s', flush=True); t0 = time.time()
    if step % 4000 == 0 or step == total:
        print(f'val perplexity {val():.1f}', flush=True)
        torch.save({'model': model.state_dict(), 'opt': opt.state_dict(), 'step': step, 'seen': seen}, out + '.tmp')
        os.replace(out + '.tmp', out)
