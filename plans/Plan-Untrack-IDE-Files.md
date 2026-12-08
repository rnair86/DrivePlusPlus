# Plan: Untrack IDE files

## Brief Description

Stop tracking IntelliJ files that are regenerated from Gradle or are personal.

## Implementation Strategy

`git rm --cached` on `.idea/modules.xml`, both `.iml` files and `.idea/material_theme_project_new.xml`, then add `*.iml` to `.gitignore` (`.idea` is already ignored).

## Impacted Services

None. Repository configuration only.

## Architecture Justification

The Gradle build is the source of truth for modules. Shared settings under `.idea/` stay tracked.

## Risk Assessment

Pulling this commit deletes these files from other checkouts. IntelliJ regenerates the module files on Gradle reload; copy the theme file first to keep it.

## Execution Checklist

- [x] Untrack the files
- [x] Add ignore rules
- [x] Verify the files stay ignored and Gradle still configures
