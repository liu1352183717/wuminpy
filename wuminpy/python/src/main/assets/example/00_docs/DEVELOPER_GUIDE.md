# WuminPy example developer guide

Use the numbered examples as the source of truth. They are designed to be small,
focused and runnable from the app.

## Script categories

- Normal scripts: `.py`, no Activity UI required.
- UI scripts: `.ui.py`, opened through the UI-script entry so an Activity exists.
- Automation scripts: files marked `# @require: wumin.auto`; accessibility must be enabled.
- Plugin scripts: files marked `# @require: wumin.plugin`; can also be loaded by the plugin host.
- AI scripts: files marked `# @require: wumin.ai`; may require model/provider config for real LLM calls.

## Recommended patterns

- Keep examples short and explicit. One file should teach one feature area.
- Use `flush=True` on prints so log output appears immediately in Android.
- Guard optional services such as accessibility, overlay and network.
- Use `wumin.util.files` for app-scoped data instead of hard-coded public paths.
- Prefer `wumin.util.android` and `wumin.util.intent` helpers before direct Java bridge calls.
- Use `wumin.util.loader.set_script_dir(__file__)` before loading sibling jar/dex/so files.

## Quick checks

Run syntax checks for this directory. The checker uses `ast.parse`, so it does
not create `__pycache__` files in assets:

```bash
python run_tests.py --compile-only
```

Run safe non-UI smoke examples:

```bash
python run_tests.py --run-safe
```

On Android, examples that call Java bridge APIs must run inside WuminPy, not a
desktop Python interpreter.

## Naming rules

- Use numbered files for visible examples.
- Keep one concept per file.
- Prefer English ASCII file names so Android asset lists, zip tools and desktop
  scripts handle them consistently.
- Avoid compatibility-only wrappers. Rename a useful old script into the
  numbered sequence, or delete it if the numbered example already covers it.
