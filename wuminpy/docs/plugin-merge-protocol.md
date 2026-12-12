# Merged Plugin Package Protocol

`merged` plugins are build-time inputs for generated APKs. They are merged into
the final APK and run in-process without installing a separate plugin APK.

## Artifact

Use `.wmpkg` for merged plugins. It is a zip file with this layout:

```text
my-plugin.wmpkg
├─ plugin.json
├─ classes.dex
├─ assets/
│  └─ ...
└─ lib/
   └─ arm64-v8a/
      └─ xxx.so
```

## plugin.json

```json
{
  "pluginId": "com.example.sysinfo",
  "pluginName": "System Info",
  "pluginType": "merged",
  "versionCode": 1,
  "versionName": "1.0.0",
  "entryClass": "com.example.plugin.sysinfo.SysInfoPlugin",
  "protocolVersion": 1,
  "autoActivate": true,
  "permissions": []
}
```

`serviceClassName` is also accepted and is normalized to `entryClass` during
packaging. The entry class must implement `com.wumin.plugin.sdk.IPluginHost`.

## Merge Rules

Allowed entries:

- `plugin.json`
- `classes.dex`
- `assets/**`
- `lib/<abi>/*.so`

Rejected entries:

- `AndroidManifest.xml`
- `resources.arsc`
- `res/**`
- `META-INF/**`
- extra dex files such as `classes2.dex`
- any path traversal entry

The builder appends plugin dex as the next `classesN.dex`, places plugin assets
under `assets/merged_plugins/<pluginId>/`, copies native libs to `lib/<abi>/`,
and writes metadata to `assets/plugins/plugin-index.json`.

## Runtime

`plugin-runtime` discovers merged plugins from `assets/plugins/plugin-index.json`
and loads the entry class through the generated APK classloader. No DexLoader or
external package install is used.

`apk_local` remains supported for plugin APK files bundled under
`assets/plugins/*.apk`. `apk_native` remains an installed external APK model.
