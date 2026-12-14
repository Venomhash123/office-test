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

## Limitations

- Not a full MS Office replacement. No charts, pivot tables or conditional formatting yet. Formulas: 65+ functions incl. VLOOKUP, HLOOKUP, INDEX, MATCH, SUMIFS, COUNTIFS, text functions.
- Docs: no images or table editing. Slides: no images or shapes.
- Legacy .xls / .doc / .ppt are not supported; re-save as .xlsx / .docx / .pptx.
- The Android UI code was written without access to the Android SDK. Only the document engine (`core` package) was
  compiled and tested. If the build reports errors, send them back and they can be fixed quickly.
