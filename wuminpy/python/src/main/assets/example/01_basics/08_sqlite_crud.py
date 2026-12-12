"""SQLite CRUD example using Python's built-in sqlite3 module."""

import sqlite3


def main():
    connection = sqlite3.connect(":memory:")
    connection.execute("CREATE TABLE items(id INTEGER PRIMARY KEY, name TEXT, score INTEGER)")
    connection.executemany(
        "INSERT INTO items(name, score) VALUES(?, ?)",
        [("alpha", 10), ("beta", 20), ("gamma", 30)],
    )
    rows = connection.execute("SELECT id, name, score FROM items ORDER BY score DESC").fetchall()
    print("rows:", rows, flush=True)

    connection.execute("UPDATE items SET score = ? WHERE name = ?", (99, "beta"))
    updated = connection.execute("SELECT name, score FROM items WHERE name = ?", ("beta",)).fetchone()
    print("updated:", updated, flush=True)

    connection.execute("DELETE FROM items WHERE name = ?", ("alpha",))
    count = connection.execute("SELECT COUNT(*) FROM items").fetchone()[0]
    print("count:", count, flush=True)

    connection.close()
    print("SQLITE_CRUD_OK", flush=True)


main()
