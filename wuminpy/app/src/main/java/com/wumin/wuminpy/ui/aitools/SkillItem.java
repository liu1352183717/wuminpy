package com.wumin.wuminpy.ui.aitools;

/** A single skill displayed in the AI tools management panel. */
class SkillItem {
    final String id;          // directory name under skills/ (e.g. "android_developer/master")
    final String name;        // from YAML front matter: name
    final String description; // from YAML front matter: description
    final String version;     // from YAML front matter: version
    final String filePath;    // absolute path to SKILL.md
    final boolean isBuiltin;  // true = bundled with app, false = user-created

    SkillItem(String id, String name, String description, String version,
              String filePath, boolean isBuiltin) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.version = version;
        this.filePath = filePath;
        this.isBuiltin = isBuiltin;
    }
}
