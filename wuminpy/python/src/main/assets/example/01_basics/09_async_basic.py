"""Basic asyncio example."""

import asyncio


async def worker(name, delay):
    await asyncio.sleep(delay)
    print("worker:", name, flush=True)
    return name.upper()


async def main():
    results = await asyncio.gather(
        worker("one", 0.2),
        worker("two", 0.1),
        worker("three", 0.3),
    )
    print("results:", results, flush=True)
    print("ASYNC_BASIC_OK", flush=True)


asyncio.run(main())
