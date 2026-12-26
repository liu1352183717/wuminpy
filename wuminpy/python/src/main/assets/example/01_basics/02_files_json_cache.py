"""App-scoped files, cache files and JSON persistence."""

import json
import time

from wumin.util import files


def main():
    data_dir = files.ensure_dir(files.path("examples"))
    cache_dir = files.ensure_dir(files.cache_path("examples"))
    json_path = files.path("examples", "profile.json")
    log_path = files.cache_path("examples", "last-run.txt")

    profile = files.read_json(json_path, default={}) or {}
    runs = int(profile.get("runs", 0)) + 1
    profile.update({
        "name": "WuminPy example",
        "runs": runs,
        "updated_at": int(time.time()),
    })

    files.write_json(json_path, profile)
    files.write_text(log_path, "run=%s\njson=%s\n" % (runs, json_path))

    print("data_dir:", data_dir, flush=True)
    print("cache_dir:", cache_dir, flush=True)
    print("json:", json.dumps(files.read_json(json_path), ensure_ascii=False), flush=True)
    print("cache_text:", files.read_text(log_path).strip(), flush=True)
    print("list data:", [files.basename(p) for p in files.list_dir(data_dir)], flush=True)
    print("FILES_JSON_CACHE_OK", flush=True)


main()
