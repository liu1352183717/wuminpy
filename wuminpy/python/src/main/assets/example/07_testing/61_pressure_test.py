"""Small runtime pressure test."""

import gc
import time


def main():
    started = time.time()
    total = 0
    for round_index in range(20):
        values = [i * i for i in range(2000)]
        total += sum(values)
        if round_index % 5 == 0:
            gc.collect()
            print("round:", round_index, "total:", total, flush=True)
    print("elapsed_ms:", int((time.time() - started) * 1000), flush=True)
    print("PRESSURE_TEST_OK", flush=True)


main()
