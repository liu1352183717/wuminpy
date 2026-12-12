# @require: wumin_ai
"""Use built-in AI helper tools directly without calling an LLM."""

from wumin_ai.tools.builtin_helpers import clipboard, get_device_info, get_device_time


def main():
    print("time:", get_device_time(), flush=True)
    print("device_info:\n" + get_device_info(), flush=True)
    print("clipboard before:", clipboard(action="read"), flush=True)
    print("clipboard write:", clipboard(action="write", text="Hello from AI tools demo"), flush=True)
    print("clipboard after:", clipboard(action="read"), flush=True)
    print("AI_TOOLS_DEMO_OK", flush=True)


main()
