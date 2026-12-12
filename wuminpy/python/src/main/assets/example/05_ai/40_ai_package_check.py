# @require: wumin_ai
"""AI package import, config and tool registry smoke test."""

import json


def main():
    from wumin_ai.core.config import get_max_tool_rounds
    from wumin_ai.llm import get_llm
    from wumin_ai.tools import get_all_tools

    config = {
        "provider_index": 0,
        "api_type": "openai_compat",
        "api_key": "",
        "base_url": "https://example.invalid/v1",
        "model_name": "test-model",
        "stream": False,
    }
    client = get_llm(config)
    tools = get_all_tools(config)
    names = [tool.get("function", {}).get("name", "") for tool in tools]

    print("llm_client:", client.__class__.__name__, flush=True)
    print("max_tool_rounds:", get_max_tool_rounds(), flush=True)
    print("tool_count:", len(tools), flush=True)
    print("tool_sample:", json.dumps(names[:15], ensure_ascii=False), flush=True)
    print("AI_PACKAGE_CHECK_OK", flush=True)


main()
