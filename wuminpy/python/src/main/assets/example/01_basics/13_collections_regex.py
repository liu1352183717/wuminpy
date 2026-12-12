"""Everyday Python patterns with collections, itertools and re."""

import collections
import itertools
import re


def main():
    words = "apple banana apple cherry banana apple".split()
    counter = collections.Counter(words)
    deque = collections.deque(["first", "second"], maxlen=3)
    deque.append("third")

    pairs = list(itertools.pairwise([1, 2, 3, 4]))
    phones = re.findall(r"1[3-9]\d{9}", "call 13800138000 or 13900139000")

    print("counter:", dict(counter), flush=True)
    print("deque:", list(deque), flush=True)
    print("pairs:", pairs, flush=True)
    print("phones:", phones, flush=True)
    print("COLLECTIONS_REGEX_OK", flush=True)


main()
