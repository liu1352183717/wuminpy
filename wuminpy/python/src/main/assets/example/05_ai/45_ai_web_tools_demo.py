"""Demonstrate AI web search and fetch helpers."""

from wumin_ai.tools.web_helpers import web_fetch, web_search


def main():
    query = "Python asyncio tutorial"
    print("web_search sample:", flush=True)
    search_result = web_search(query, max_results=2)
    print(search_result[:500], flush=True)

    print("web_fetch sample:", flush=True)
    fetch_result = web_fetch("https://example.com")
    print(fetch_result[:300], flush=True)
    print("AI_WEB_TOOLS_DEMO_OK", flush=True)


main()
