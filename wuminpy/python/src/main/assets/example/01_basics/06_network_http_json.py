"""Network request pattern with timeout and JSON handling."""

import json
import urllib.error
import urllib.request


def fetch_json(url, timeout=8):
    request = urllib.request.Request(url, headers={"User-Agent": "WuminPy-example/1.0"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        charset = response.headers.get_content_charset() or "utf-8"
        text = response.read().decode(charset, errors="replace")
        return json.loads(text)


def main():
    url = "https://httpbin.org/json"
    try:
        data = fetch_json(url)
        print("title:", data.get("slideshow", {}).get("title"), flush=True)
        print("NETWORK_HTTP_JSON_OK", flush=True)
    except urllib.error.URLError as exc:
        print("network unavailable or blocked:", repr(exc), flush=True)
    except Exception as exc:
        print("request failed:", repr(exc), flush=True)


main()
