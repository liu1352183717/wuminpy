# @require: wumin_ai
"""Local vector utility pattern for lightweight semantic memory demos."""

from wumin_ai.tools.vector_utils import get_local_embedding


def cosine(a, b):
    dot = sum(x * y for x, y in zip(a, b))
    na = sum(x * x for x in a) ** 0.5
    nb = sum(y * y for y in b) ** 0.5
    return 0.0 if not na or not nb else dot / (na * nb)


samples = [
    "Python script runs inside Android.",
    "WuminPy can automate Android screens.",
    "The plugin system exposes RPC methods.",
]
query = "Android automation script"

query_vec = get_local_embedding(query)
ranked = []
for text in samples:
    ranked.append((round(cosine(query_vec, get_local_embedding(text)), 4), text))

for score, text in sorted(ranked, reverse=True):
    print(score, text, flush=True)

print("AI_MEMORY_VECTOR_DEMO_OK", flush=True)
