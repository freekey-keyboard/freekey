"""Writes the swipe network of train.py for SwipeModel.java: big-endian floats.
   export.py swipe.pt traces.npz swipe.bin
Each letter is divided by how often the network says it on the traces, to the power PRIOR: the network has learned
the letters of the words people swiped, the dictionaries already know which words are likely."""
import struct, sys
import numpy as np, torch
from train import Net, features, C, H

PRIOR = 0.3

m = Net()
m.load_state_dict(torch.load(sys.argv[1])["model"])
m.eval()
d = np.load(sys.argv[2])
xs = np.split(d["x"], np.cumsum(d["lens"])[:-1])
total, points = torch.zeros(27), 0
with torch.no_grad():
    for i in np.random.default_rng(0).choice(len(xs), min(20000, len(xs)), replace=False):
        total += m(features(torch.from_numpy(xs[i]))[None], torch.tensor([len(xs[i])]))[0].exp().sum(0)
        points += len(xs[i])
w = {k: v.detach().clone() for k, v in m.state_dict().items()}
w["out.bias"] -= PRIOR * (total / points).log()
with open(sys.argv[3], 'wb') as f:
    f.write(struct.pack('>ii', C, H))
    for k in ['conv.weight', 'conv.bias'] + [p + s for s in ('', '_reverse') for p in ('gru.weight_ih_l0', 'gru.weight_hh_l0', 'gru.bias_ih_l0', 'gru.bias_hh_l0')] + ['out.weight', 'out.bias']:
        f.write(w[k].numpy().astype('>f4').tobytes())
