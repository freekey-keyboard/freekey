"""Writes the network for NeuralModel.java: int8 rows with a float scale each, big-endian.
   export.py model.pt vocab out.bin
Format: int v, e, h; v UTF display forms (two empty first: start of a sentence, unknown); int n, then n (UTF lowercase token, int id);
emb v x e int8, v float scales; v float biases; W_ih 4h x e, W_hh 4h x e (int8 + scales); 4h float biases; W_hr e x h (int8 + scales)."""
import os, struct, sys
import numpy as np, torch
from common import LM, V, code, vocab

m = LM()
m.load_state_dict(torch.load(sys.argv[1])['model'])
words, raw = vocab(sys.argv[2])
sd = {k: v.detach().float().numpy() for k, v in m.state_dict().items()}
e, h = sd['emb.weight'].shape[1], sd['rnn.weight_hh_l0'].shape[0] // 4


def utf(s):
    b = s.encode('utf-8')  # Java's modified UTF-8 differs only for NUL and outside the BMP: neither is in a word
    return struct.pack('>H', len(b)) + b


def rows(a):
    scale = np.abs(a).max(axis=1) / 127
    scale[scale == 0] = 1
    q = np.clip(np.round(a / scale[:, None]), -127, 127).astype(np.int8)
    return q.tobytes() + scale.astype('>f4').tobytes(), np.abs(q * scale[:, None] - a).max()


with open(sys.argv[3], 'wb') as f:
    f.write(struct.pack('>3i', V + 2, e, h))
    for w in ['', ''] + words[:V]: f.write(utf(w))
    aliases = [(k, code(x)) for k, x in raw.items() if x is not None and x < V]
    f.write(struct.pack('>i', len(aliases)))
    for k, x in aliases: f.write(utf(k) + struct.pack('>i', x))
    b, worst = rows(sd['emb.weight']); f.write(b)
    f.write(sd['bias'].astype('>f4').tobytes())
    for name in ('rnn.weight_ih_l0', 'rnn.weight_hh_l0'):
        b, err = rows(sd[name]); f.write(b); worst = max(worst, err)
    f.write((sd['rnn.bias_ih_l0'] + sd['rnn.bias_hh_l0']).astype('>f4').tobytes())
    b, err = rows(sd['rnn.weight_hr_l0']); f.write(b); worst = max(worst, err)
print(f'{sys.argv[3]}: {os.path.getsize(sys.argv[3]) / 1e6:.1f} MB, worst rounding {worst:.4f}')
