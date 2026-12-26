"""File operations using the wumin.util.files helper API."""

from wumin.util import files


def main():
    base = files.ensure_dir(files.path("examples", "file_ops"))
    source = files.path(base, "note.txt")
    copied = files.path(base, "note_copy.txt")
    moved = files.path(base, "note_moved.txt")

    files.write_text(source, "hello from wumin files\n")
    files.copy(source, copied)
    files.move(copied, moved)

    print("base:", base, flush=True)
    print("source:", files.read_text(source).strip(), flush=True)
    print("moved_exists:", files.exists(moved), flush=True)
    print("copy_removed:", not files.exists(copied), flush=True)

    files.remove(moved)
    files.remove(source)
    print("FILES_OPS_OK", flush=True)


main()
