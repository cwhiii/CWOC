# Tags

- [Tag Features](#tag-features)
- [Tag Editor (Settings)](#tag-editor-settings)
- [Using Tags](#using-tags)


Tags organize chits into categories. They support a hierarchical tree structure with parent/child relationships (e.g., `Work/Projects/Alpha`).

## Tag Features

- **Hierarchical** — Use `/` to create nested tags. Filtering by a parent tag includes all children
- **Parents are real tags** — Saving `Work/Projects/Alpha` also creates `Work` and `Work/Projects` as ordinary tags that you can edit, recolor, share or delete like any other. Deleting a parent also deletes its children
- **Favorites** — Star tags to pin them to the top of filter lists
- **System tags** — Auto-assigned based on chit properties (Calendar, Tasks, Notes, Checklists, Alerts, Projects, Habits)
- **User tags** — Created and managed in [Settings → Tag Editor](/frontend/html/settings.html#tags)

## Tag Editor (Settings)

- Tree view showing all tags with expand/collapse
- Create new tags at any level
- Edit tag names
- Delete tags (removes from all chits)
- **Merge into another tag** — Open a tag, press the small **Merge** button, and pick a target tag. Every chit with this tag moves to the target, sub-tags move under the target (combined with same-named ones already there), and this tag is removed
- Mark tags as favorites
- "+" button to add child tags under any parent

## Using Tags

- **In the editor** — The Tags zone lets you add/remove tags with autocomplete
- **In filters** — The sidebar Tags filter shows a multi-select list with search
- **In search** — Prefix with `#` to search by tag: `#work`, `#personal/health`

---

**See also:** [Filtering & Sorting](/frontend/html/help.html#filters) · [Global Search](/frontend/html/help.html#global-search) · [Chit Editor](/editor)
