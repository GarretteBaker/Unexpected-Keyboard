#!/usr/bin/env python3
"""Generate the word bigram table 'assets/ngrams/<lang>.bin' from a corpus of
sentences.

Usage: gen_ngrams.py <lang> <sentences.tsv[.bz2]>

The input is a Tatoeba export (https://tatoeba.org/en/downloads, sentences
per language, CC BY 2.0 FR): one sentence per line, the text is the last
tab-separated field.

Words are lower-cased. The table contains:
- the probability of each of the most frequent words,
- for each of these words, the words that most often follow it, with the
  probability left after absolute discounting, and the weight to give to the
  word probabilities for words that are not listed.

Format, big endian:
  "UKNG" version:u8
  total_tokens:i32 n_words:i32 n_bigrams:i32
  n_words times:  word:(len:u16, utf8)  cost:u16  backoff:u16  n_following:u16
  n_bigrams times: word_id:u16  cost:u16
A cost is [-1000 * ln(p)] capped to 65535. The words following a word are
sorted by decreasing probability. Word 0 is the sentence start "<s>".
"""
import bz2, collections, math, re, struct, sys

MAX_WORDS = 30000
MIN_WORD_COUNT = 3
MAX_BIGRAMS = 160000
MIN_BIGRAM_COUNT = 3
MAX_FOLLOWING = 400
DISCOUNT = 0.75
START = "<s>"

# A quarter of the English sentences of Tatoeba are about "Tom" and "Mary".
# They are left out, otherwise "Tom" is the most likely word in most contexts.
SKIP = re.compile(r"\b(Tom|Mary)\b")

TOKEN = re.compile(r"[^\W\d_]+(?:'[^\W\d_]+)*|[.!?]+")

def tokens(sentence):
    """Words of a sentence, [START] marks the start of each sentence."""
    out = [START]
    sentence = sentence.replace("’", "'").lower()
    for t in TOKEN.findall(sentence):
        if t[0] in ".!?":
            if out[-1] != START:
                out.append(START)
        else:
            out.append(t)
    if out[-1] == START:
        out.pop()
    return out

def cost(p):
    return min(65535, max(0, round(-1000 * math.log(p))))

def main(lang, path):
    opener = bz2.open if path.endswith(".bz2") else open
    uni = collections.Counter()
    bi = collections.Counter()
    with opener(path, "rt", encoding="utf-8") as inp:
        for line in inp:
            if SKIP.search(line):
                continue
            toks = tokens(line.rstrip("\n").split("\t")[-1])
            uni.update(toks)
            bi.update(zip(toks, toks[1:]))
    total = sum(c for w, c in uni.items() if w != START)
    words = [START] + [w for w, c in uni.most_common(MAX_WORDS)
                       if c >= MIN_WORD_COUNT and w != START][:MAX_WORDS - 1]
    ids = {w: i for i, w in enumerate(words)}
    kept = [(c, a, b) for (a, b), c in bi.items()
            if c >= MIN_BIGRAM_COUNT and a in ids and b in ids and b != START]
    kept.sort(reverse=True)
    following = collections.defaultdict(list)
    n_bigrams = 0
    for c, a, b in kept:
        if n_bigrams >= MAX_BIGRAMS:
            break
        if len(following[a]) < MAX_FOLLOWING:
            following[a].append((c, b))
            n_bigrams += 1
    out = bytearray()
    out += b"UKNG" + struct.pack(">Biii", 1, total, len(words), n_bigrams)
    tail = bytearray()
    for w in words:
        fol = following.get(w, [])
        # Tokens that follow [w], sentence ends included.
        ctx = uni[w]
        kept_mass = sum((c - DISCOUNT) / ctx for c, _ in fol)
        backoff = max(1e-6, 1. - kept_mass)
        p = 1e-9 if w == START else uni[w] / total
        wb = w.encode("utf-8")
        out += struct.pack(">H", len(wb)) + wb
        out += struct.pack(">HHH", cost(p), cost(backoff), len(fol))
        for c, b in fol:
            tail += struct.pack(">HH", ids[b], cost((c - DISCOUNT) / ctx))
    out += tail
    dst = f"assets/ngrams/{lang}.bin"
    with open(dst, "wb") as f:
        f.write(out)
    print(f"{dst}: {len(out)} bytes, {total} tokens, {len(words)} words, "
          f"{n_bigrams} bigrams")

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
