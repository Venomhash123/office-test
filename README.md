# OfficeLite

A small, fully offline office suite for Android 7.0+ (API 24). Original code, no external document libraries.

- **WPS-style ribbon** (Home / Insert / View tabs) in all three apps, home screen with **recent files** and **ready templates**, **auto-save recovery** after a crash, **PDF export** for sheets, docs and slides.
- **Sheets** (.xlsx): pinch zoom, auto-fit columns/rows, drag-resize, font size/colour, borders, alignment, formulas, formatting, sheet tabs, undo/redo, fill, sort, insert/delete rows and columns,
  full **Paste Special** (all, values, values+formats, formulas, formats, link, add/subtract/multiply/divide,
  skip blanks, transpose), **extract one sheet as values only**, **save whole workbook as values only**.
- **Docs** (.docx): font name, font size, bold, italic, underline, colour, highlight, undo/redo, numbering, alignment, bullets, headings, find/replace, PDF export.
- **Slides** (.pptx): title + bullet slides, themes, reorder, duplicate, full-screen presenter, PDF export.

## Build the APK with GitHub

1. Create a new GitHub repository and upload everything in this folder (including `.github/workflows/build.yml`;
   drag-and-drop in the browser can skip hidden folders, so use `git push` or create that file by hand if it is missing).
2. Open the **Actions** tab, then **Build APK**, then wait for the green tick.
3. Download the artifact **OfficeLite-debug-apk**, unzip it, and install `app-debug.apk` on the phone
   (allow "install unknown apps").

You can also open the folder in Android Studio and press Run.

## Sheets: core grid

- Excel-size grid: 1,048,576 rows x 16,384 columns (A..XFD). Storage is sparse, so empty space costs nothing. Use
  **View > Go to** (or tap the cell-reference box) to jump: `B7`, `A1:C5`, `A:C`, `3:9`, `XFD1048576`.
- Selection: single cell, range (drag after long-press), row / column (tap header), select all, and **multiple ranges**
  (Home > Multi-select, then tap / drag / tap headers to add ranges). Format, clear and size commands apply to every range;
  copy / cut need a single range.
- Whole-row / column / sheet selections are clamped to the used area for operations (formatting adds a 200-row /
  26-column margin), so nothing walks a million rows.
- Cut / copy / paste and Paste Special, Undo / Redo (100 steps, bounded by a 400k-cell memory budget).
- Fill handle (blue square at the selection corner): drag to auto-fill. Numbers continue as a linear trend, `Item 1`,
  `A-007`, months, weekdays continue, single numbers are copied, formulas get shifted references, styles are copied.
- Cells tab: insert / delete rows, columns and cells (shift down / right / up / left), Merge & Center / Unmerge,
  hide / unhide rows, columns and sheets (long-press a sheet tab), row height and column width (drag the header border,
  or exact values in points / characters), auto-fit column / row (also double-tap a header border).
- Merges, hidden rows / columns / sheets, sizes are saved in .xlsx and read back.
- Formulas accept whole-column and whole-row ranges (`SUM(A:A)`, `SUM(1:1)`).

Known limits: inserting / deleting *cells* (not whole rows / columns) does not rewrite formula references that point at
the shifted cells; `A:A`-style references are not rewritten when columns are inserted; hiding the whole sheet's rows
is refused; a merge cannot be cut by a cell shift (unmerge first).

## Limitations

- Not a full MS Office replacement. No charts, pivot tables or conditional formatting yet. Formulas: 65+ functions incl. VLOOKUP, HLOOKUP, INDEX, MATCH, SUMIFS, COUNTIFS, text functions.
- Docs: no images or table editing. Slides: no images or shapes.
- Legacy .xls / .doc / .ppt are not supported; re-save as .xlsx / .docx / .pptx.
- The Android UI code was written without access to the Android SDK. Only the document engine (`core` package) was
  compiled and tested. If the build reports errors, send them back and they can be fixed quickly.
