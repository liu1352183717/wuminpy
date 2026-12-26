"""Use built-in AI helper tools for file search and directory exploration."""

from wumin.util import files
from wumin.ai.tools.builtin_helpers import directory_tree, list_directory, search_content, search_files


def main():
    root = files.ensure_dir(files.path("examples", "ai_search_demo"))
    files.write_text(
        files.path(root, "notes.py"),
        "def hello():\n    print('hello wuminpy')\n",
    )
    files.write_text(
        files.path(root, "readme.txt"),
        "WuminPy AI helpers can search files and content.\n",
    )

    print("directory_tree:", flush=True)
    print(directory_tree(root), flush=True)
    print("list_directory:", list_directory(root), flush=True)
    print("search_files:", search_files("readme", root), flush=True)
    print("search_content:", flush=True)
    print(search_content("hello", root), flush=True)

    files.remove(root)
    print("AI_FILE_SEARCH_DEMO_OK", flush=True)


main()
