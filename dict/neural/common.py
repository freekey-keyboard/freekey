"""What train.py and export.py share: the network and its vocabulary."""
import torch
from torch import nn

V = 32000  # words of the network; ids: 0 start of a sentence, 1 unknown, 2 + rank


def vocab(path):
    """The words of a vocabulary written by vocab.py, most frequent first, and the index of each lowercase form."""
    words, raw, ids = [], {}, {}
    for l in open(path, encoding='utf-8'):
        f = l.rstrip('\n').split('\t')
        if f[0] == '=':
            raw[f[1]] = ids.get(f[2]); continue
        ids[f[0]] = len(words); raw[f[0].lower()] = len(words); words.append(f[0])
    return words, raw


def code(x): return x + 2 if x < V else 1


class LM(nn.Module):
    """Word LSTM with a projection; the output reuses the input embeddings."""
    def __init__(s, E=160, H=512):
        super().__init__()
        s.emb = nn.Embedding(V + 2, E)
        s.rnn = nn.LSTM(E, H, proj_size=E, batch_first=True)
        s.bias = nn.Parameter(torch.zeros(V + 2))
        nn.init.normal_(s.emb.weight, std=0.05)

    def forward(s, x, state=None):
        h, state = s.rnn(s.emb(x), state)
        return h, state

    def logits(s, h): return h @ s.emb.weight.T + s.bias
