# @require: wumin_plugin
"""Calculator plugin example using exported RPC methods."""

from wumin_plugin import export


@export
def add(a=0, b=0):
    return {"operation": "add", "a": a, "b": b, "result": a + b}


@export
def multiply(a=0, b=0):
    return {"operation": "multiply", "a": a, "b": b, "result": a * b}


if __name__ == "__main__":
    print("add:", add(3, 5), flush=True)
    print("multiply:", multiply(4, 7), flush=True)
    print("PLUGIN_CALCULATOR_OK", flush=True)
