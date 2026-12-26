"""Read and write JSON, CSV and plain text in app-scoped files."""

import csv
import io
import json

from wumin.util import files


def main():
    root = files.ensure_dir(files.path("examples", "data_formats"))
    profile_path = files.path(root, "profile.json")
    csv_path = files.path(root, "items.csv")

    profile = {"name": "WuminPy", "skills": ["python", "android"]}
    files.write_json(profile_path, profile)
    print("json:", json.dumps(files.read_json(profile_path), ensure_ascii=False), flush=True)

    output = io.StringIO()
    writer = csv.DictWriter(output, fieldnames=["id", "name"])
    writer.writeheader()
    writer.writerow({"id": 1, "name": "button"})
    files.write_text(csv_path, output.getvalue())

    with open(csv_path, "r", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    print("csv_rows:", rows, flush=True)

    files.remove(profile_path)
    files.remove(csv_path)
    print("DATA_FORMATS_OK", flush=True)


main()
