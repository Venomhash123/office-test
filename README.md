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

- Phone-sized grid: 10,000 rows x 100 columns (A..CV), set by `Workbook.MAX_ROWS` / `MAX_COLS`. Opened files that use more
  cells get as much room as they need. Use **View > Go to** (or tap the cell-reference box) to jump: `B7`, `A1:C5`, `A:C`, `3:9`.
- Selection: single cell, range (drag after long-press), row / column (tap header), select all, and **multiple ranges**
  (Home > Multi-select, then tap / drag / tap headers to add ranges). Format, clear and size commands apply to every range;
  copy / cut need a single range.
- Selecting whole rows / columns / the sheet and formatting it sets a **column / row style** (like Excel): empty cells show it
  and anything typed later inherits it. Every operation (format, clear, copy, sort,
  fill, hide, size) acts exactly on the selected area.
- Cut / copy / paste and Paste Special; Undo / Redo up to 200 steps. Each step stores only the cells it changed (plus
  one baseline copy), so big sheets do not eat memory.
- Fill handle (blue square at the selection corner): drag to auto-fill. Numbers continue as a linear trend, `Item 1`,
  `A-007`, months, weekdays continue, single numbers are copied, formulas get shifted references, styles are copied.
- Cells tab: insert / delete rows, columns and cells (shift down / right / up / left), Merge & Center / Unmerge,
  hide / unhide rows, columns and sheets (long-press a sheet tab), row height and column width (drag the header border,
  or exact values in points / characters), auto-fit column / row (also double-tap a header border).
- Formula references are rewritten on every insert / delete, including partial cell shifts, `A:A` / `1:1` ranges and
  references from other sheets (`Sheet2!A1`). A shift that would cut a merged cell offers to unmerge it first.
- Merges, hidden rows / columns / sheets, sizes and column / row styles are saved in .xlsx and read back.
- Formulas accept whole-column and whole-row ranges (`SUM(A:A)`, `SUM(1:1)`).

## Limitations

- Not a full MS Office replacement. No charts or pivot tables yet. Formulas: 202 functions (see "Sheets: formulas and functions").
- Docs: no images or table editing. Slides: no images or shapes.
- Legacy .xls / .doc / .ppt are not supported; re-save as .xlsx / .docx / .pptx.
- The Android UI code was written without access to the Android SDK. Only the document engine (`core` package) was
  compiled and tested. If the build reports errors, send them back and they can be fixed quickly.

## Sheets: formatting

- Font family (Calibri, Arial, Times New Roman, Courier New ... picker), size, bold / italic / underline / strikethrough.
- Text colour and fill colour: full palette (theme colours with shades, standard colours, hex input, "No fill"/"Automatic").
- Alignment: horizontal (left / centre / right / justify), vertical (top / middle / bottom), wrap text (rows auto-fit), indent, orientation (angles, vertical, stacked, custom angle).
- Borders: all / outside / inside / top / bottom / left / right / none, with line style (thin, medium, thick, dashed, dotted, double) and colour.
- Number formats: General, Number, Currency (₹ $ € £ ¥), Date, Time, Percentage, Scientific, Text, Custom code with live preview.
- Cell styles: ~40 built-in (Good / Bad / Neutral, Headings, Title, Total, Accent tints, ...) plus custom styles saved on the device.
- All of it is saved to and loaded from .xlsx (fonts, borders, alignment, number-format codes, theme colours).

- Named cell styles stay linked: redefine a style ("Save style from the active cell" with an existing name) and every cell using it updates; the style names are stored in the .xlsx.
- Merged cells draw their borders from the cells on each outer edge.

Note: Android only ships a few font families, so named fonts are drawn with the closest built-in one (sans / serif / monospace / condensed ...); the name itself is kept in the file.

## Sheets: conditional formatting

Ribbon tab **Conditional**:
- Highlight cells: greater / less / between / equal / not equal, text contains / begins / ends, duplicate / unique, blank, errors.
- Top / bottom: top or bottom N items or N %, above / below average.
- Data bars, colour scales (2 and 3 colour), icon sets (arrows, traffic lights, symbols, flags, stars, triangles, ratings; reverse order, icon only).
- New rule with a custom formula (relative to the first cell of the range, e.g. `=$B2>100`), operands can be `=cell` references.
- Manage rules: priority up / down, stop-if-true, edit, change format, change range, delete; clear from selection / sheet.
- Rules are undoable, follow cell copy / cut / paste (formats), fill-drag and row/column insert/delete, and are saved to and read from .xlsx (cfRule + dxf styles), so they open in other spreadsheet apps.

## Sheets: formulas and functions

202 functions, written from scratch (no copied engine). The evaluator parses every formula into a tree and
computes values of type number / text / TRUE-FALSE / error / array / reference / LAMBDA.

- **Math** SUM PRODUCT SUMPRODUCT SUBTOTAL ABS SQRT POWER MOD QUOTIENT INT ROUND* TRUNC CEILING FLOOR MROUND EVEN ODD
  FACT COMBIN GCD LCM EXP LN LOG trig functions RAND RANDBETWEEN ...
- **Statistical** AVERAGE MIN MAX COUNT COUNTA COUNTBLANK MEDIAN MODE STDEV VAR LARGE SMALL RANK PERCENTILE QUARTILE
  and COUNTIF(S) SUMIF(S) AVERAGEIF(S) MAXIFS MINIFS (operators, wildcards, blanks)
- **Logical** IF IFS SWITCH IFERROR IFNA AND OR XOR NOT CHOOSE, IS* tests
- **Lookup** VLOOKUP HLOOKUP LOOKUP XLOOKUP MATCH XMATCH INDEX INDIRECT (A1 and R1C1) OFFSET ROW COLUMN ROWS COLUMNS ADDRESS
- **Text** CONCAT TEXTJOIN LEFT RIGHT MID LEN FIND SEARCH SUBSTITUTE REPLACE TRIM UPPER LOWER PROPER TEXT VALUE
  TEXTBEFORE TEXTAFTER ...
- **Date** TODAY NOW DATE TIME YEAR MONTH DAY WEEKDAY DATEDIF DAYS NETWORKDAYS(.INTL) WORKDAY(.INTL) EOMONTH EDATE
  WEEKNUM ISOWEEKNUM YEARFRAC
- **Dynamic arrays** FILTER SORT SORTBY UNIQUE SEQUENCE RANDARRAY TRANSPOSE VSTACK HSTACK TAKE DROP CHOOSEROWS CHOOSECOLS
  TOCOL TOROW. A result bigger than one cell spills into the cells below/right (`#SPILL!` if something is in the way);
  `A1#` refers to the whole spilled range.
- **Advanced** LET, LAMBDA (also immediate `LAMBDA(x,x*2)(4)`), MAP REDUCE SCAN BYROW BYCOL MAKEARRAY,
  **named ranges / named formulas / named lambdas** (Formulas → Name manager, Name selection; Go to accepts names;
  renaming a name or a sheet updates formulas).
- **Formulas tab** — Insert function wizard (category, search, per-argument form with live result), Name manager,
  Trace precedents / Trace dependents (tap again for the next level; links to other sheets are listed),
  Remove arrows. **AutoComplete** under the formula bar suggests functions and names while typing and shows the
  argument being typed in the signature.
- **xlsx**: functions added after Excel 2007 are saved with Excel's `_xlfn.` prefixes, spilled arrays as array
  formulas, names as defined names, TRUE/FALSE as booleans; all of it is read back.

Notes: names are not part of Undo. Dynamic arrays are saved as classic array formulas, so desktop Excel shows them
with `{}` braces but the same values.

## Performance (big workbooks)

- **Opens from saved results**: the values stored in the xlsx are shown immediately; formulas are recalculated only
  when the file has none (or uses TODAY/NOW/RAND).
- **Opening runs in the background** with an "Opening…" dialog, so the screen never freezes.
- **Switching sheets does not recalculate.**
- **Edits recalculate only the changed cell and the cells that depend on it** (a dependency graph is built in small
  idle slices after opening). Array/spill formulas fall back to a full recalculation.
- Faster formula parser (no per-token regex) and a large parse cache; faster xlsx reader.

## Data management (Data tab)

- **Sort**: A→Z / Z→A (auto-detects the header row, works on the data block around the cell), and **Sort…** with many
  levels: by value, cell colour, font colour or custom list (Sun–Sat, Jan–Dec or your own); top-to-bottom or
  left-to-right. Formulas move with their row; with a filter on, only the visible rows are sorted.
- **Filter**: drop-down in each header cell — value checklist with search, text / number / date filters
  (equals, begins/ends/contains, between, top 10 items/percent, above/below average, today / this week / month /
  quarter / year, quarter and month pickers), custom AND/OR, filter by fill or font colour. Reapply, Clear.
  **Advanced filter** with a criteria range (in place, or copy to another place, unique records).
- **Remove duplicates**, **Text to columns** (delimited with qualifier, or fixed width; General / Text / Date / skip
  per column), **Data validation** (whole, decimal, list, date, time, text length, custom formula; input message,
  stop / warning / information alerts, in-cell dropdown, Circle invalid data).
- **Subtotal** (11 functions, summary above/below, grand total, replace / remove all) and **Group & Outline** for
  rows and columns (levels, +/- buttons in the margin, Level 1/2/3, Hide / Show detail).
- Filters, validation and outlines are saved to and loaded from xlsx. SUBTOTAL ignores filtered rows and nested
  subtotals.

## Pivot tables (Pivot tab)
- **New pivot table**: source range (defaults to the current region) on any sheet; put it on a new sheet or at a cell of this sheet.
- **Fields pane**: tick a field to add it (numbers go to Values, the rest to Rows), or use **+ Add** per area: Filters, Columns, Rows, Values. Reorder with the arrows, move between areas from the field menu. Several fields per area, nested row/column fields with subtotals and grand totals.
- **Value field settings**: Sum, Count, Average, Max, Min, Product, Count Numbers, StdDev, StdDevP, Var, VarP; show values as % of grand / row / column total, running total, difference from previous, rank; custom name and number format. Several value fields at once.
- **Field settings**: sort A-Z / Z-A / by value, subtotals on or off, show or hide single items, **grouping** of dates (years, quarters, months, days) and numbers (start / end / by).
- **Slicers and Timeline**: slicer = choose the items of any field that feed the table; timeline = from / to date on a date field. Their state is shown in filter rows above the table.
- **PivotChart**: column, stacked column, bar, line and pie; tap a category to read its values.
- **Refresh / Refresh all / Change data source / Options** (name, location, grand totals, subtotals, delete). Inserting or deleting rows and columns in the source moves the source range along. Undo / redo covers every pivot change.

### Pivot tables in the xlsx file
- Every pivot table is written as a **native PivotTable** (pivotCacheDefinition, pivotCacheRecords, pivotTable parts), marked "refresh on load", so Excel, WPS and LibreOffice open it as a real, editable PivotTable (fields, grouping, filters, show-values-as, sort, grand totals). OfficeLite also keeps its own part (`xl/officelite-pivots.xml`) and reopens the pivot live from it.
- Slicers and timelines are saved as **page filters** of the PivotTable (the hidden items / date range), so Excel shows the same filtered data. Excel's own slicer objects are not written.
- Verified here with LibreOffice (opens the file, rebuilds the pivot from the cache and gets the same numbers) and openpyxl (parses every part). Not tested in Microsoft Excel itself.

### Objects on the sheet
- **Insert chart on sheet** (Pivot tab, or "Insert on sheet" in the PivotChart dialog): column, stacked column, bar, line or pie chart floating next to the pivot table. Tap to select, drag to move, drag the corner to resize, long-press for chart type / delete. It follows the table when the pivot refreshes and is saved in the xlsx as a native chart linked to the pivot cells (when the cells are contiguous).
- **Slicer and timeline panels** float over the sheet: tap an item to filter, tap again to unfilter, the red cross clears. A timeline selects months / days / years; tap a period to select it, tap another to extend the range. Move and resize like a chart.
- All of it takes part in undo / redo and moves when rows or columns are inserted or deleted.

Notes:
- Excel / WPS see charts and pivot tables as native objects; slicers become page filters there.
- The pivot output is not recalculated while you edit the source; use Refresh (or Refresh all).

## Charts (Charts tab)
- Insert from the selection (or the data region around the active cell): Column, Stacked column, Bar, Line, Pie, Doughnut, Area, Scatter, Combo. Labels and series direction are detected automatically and can be changed in Chart settings.
- Charts sit on the sheet: tap to select, drag to move, drag the corner to resize, long-press for settings. They re-read their cells whenever the sheet changes.
- Options: title, legend (none / bottom / right / top / left), data labels, gridlines, axis titles, axis min / max.
- Per series: colour, secondary axis, combo type (column / line / area), trendline (linear, exponential, polynomial 2-6, moving average, logarithmic, power) with optional equation and R squared, error bars (fixed, percentage, standard deviation, standard error).
- Sparklines (line, column, win/loss) are drawn inside cells: markers, high / low / first / last / negative points, colours, same scale for a group.
- xlsx: charts are written as native chart parts (cell references with cached values) and sparklines as the native sparkline extension, so Excel / LibreOffice show them. OfficeLite's own part keeps every option for exact reload.
- Verified here with LibreOffice and openpyxl only, not with real Excel. The Android UI code is parse-checked, not compiled, in this environment.

## Sheet management and protection (Review tab, sheet tabs)
- Tabs: tap to switch, long-press for the menu: rename, duplicate (copy), delete, move left / right / to a chosen position, tab colour, hide / unhide, protect / unprotect sheet, protect / unprotect workbook.
- Tab colour shows as a stripe on the tab; a protected sheet shows a lock on its tab.
- Cells are locked by default. Review > Unlock cells marks the cells people may still edit; Hide formulas keeps formulas out of the formula bar on a protected sheet. Both only take effect once the sheet is protected.
- Protect sheet: optional password, and a list of what stays allowed (select locked / unlocked cells, format cells / columns / rows, insert and delete rows / columns, sort, filter, pivot tables, objects). Locked cells cannot be edited, cleared, cut, pasted over, filled or sorted; ribbon buttons for forbidden actions are refused with a message.
- Protect workbook: sheets cannot be added, deleted, renamed, moved, hidden or unhidden.
- Passwords use the same 16-bit hash Excel uses inside xlsx files, so a password set in either app works in the other. That hash is weak by design: it stops accidental edits, it is not encryption and not a defence against someone who wants in.
- Saved in the xlsx as native tab colours, sheetProtection, workbookProtection and cell protection flags.

## Views and page setup (View tab)
- Freeze top row / first column / at selection; Split at selection (split panes scroll independently, split is at row/column boundaries).
- Zoom 10-400% (presets, custom, fit selection, pinch). Normal, Page Layout and Page Break Preview (Page Layout is simplified: page edges and "Page n" labels drawn on the grid, not separate paper sheets).
- Gridlines, Headings and Show formulas toggles per sheet.
- Page setup (paper, orientation, margins, scale, fit to one page wide), print area, manual page breaks. All of it is saved in and read from xlsx (sheetViews, pane, pageSetup, breaks, Print_Area).

## Touch features
- Snap scrolling to whole cells, two-finger fast scroll (4x), three-finger swipe to switch sheets, pinch shows cell reference + zoom %.
- Long-press selects a cell; release without moving opens the context menu, after a drag it shows the floating toolbar (Cut / Copy / Paste / Clear / More). Blue drag handles resize the range.
- One-handed mode (grid moved down + arrow pad, left/right side), haptic feedback on/off (View > Touch settings).
- External keyboard: arrows (Shift extend, Ctrl jump to data edge), Enter/Tab, PgUp/PgDn, Home/End, Ctrl+C/X/V/Z/Y/A/B/I/U/S/F, Ctrl/Shift+Space, Alt+=, F2, Delete, typing starts editing.

Note: the Android UI code is syntax-checked only (no Android SDK here); build on GitHub Actions and report any `error:` lines.

## Heavy files
- Streaming open: the xlsx is spooled to a temp file and read as a zip with random access. Big worksheets (over 512 KB of XML) are split into a small DOM part (formats, merges, ...) and the cells, which are read one element at a time with a fast reader (no DOM, no whole-sheet byte arrays). Shared strings are streamed too.
- Lazy sheets: of the big sheets only the first visible one is read at open; the others are read (on a worker thread, with a wait dialog) when you open the tab, or when something needs them (formula, save).
- Compact cell storage: open-addressing long-to-Cell table, shared strings for repeated numbers/text, and the 26 formatting fields of a cell now live in one shared, interned `CellStyle` (a plain data cell holds just a null reference). About 100 bytes per cell instead of about 320. Cell formatting is read/written through methods (`cell.bold()`, `cell.bold(true)`). `largeHeap` is enabled.
- Save streams each sheet into the zip (no whole-sheet string) and sorts keys as primitives.
- Already there from before: only visible cells are drawn, open from saved values (no recalculation), dependency graph built in the background and incremental recalculation after an edit.
- Measured on a desktop JVM, 4.8 million cells (3 sheets, 31 MB file): open 5 s, 486 MB heap for all loaded cells; switching to the 1.2 M cell sheet 1.1 s; save 6 s. Phone speed is not measured.

## Toolbar, view mode and dropdown arrows
- Undo / Redo are permanent icons in the top bar (next to the file name and the three-dots menu).
- Menu > "Hide toolbar" hides the ribbon; Menu > "View mode" blocks all editing (scroll, zoom, select and copy still work).
- Ribbon tabs are one scrollable line; the formula bar is compact.
- Drop-down arrows of list validations are always visible and scale with the sheet zoom.
- Opening a file keeps the "Preparing" dialog until the first frame is drawn, so no empty sheet flash.
- Two-finger gestures never open the cell editor; after a pinch the remaining finger scrolls the sheet.
- Frozen panes: selection, active cell and fill handle are drawn only inside the pane they belong to.
- Dragging along row numbers / column letters selects several whole rows / columns immediately; a press-and-hold of about 0.23 s on a cell starts range selection that follows the finger.

## Logs, progress and errors
- Menu > "App log / report a bug" shows the on-device log (breadcrumbs, caught errors, crash traces) with Copy / Share / Clear. After a crash the app offers the report on the next start.
- Opening a file or a lazy sheet shows a progress bar with percent and stage. Errors while opening / switching sheets are shown in a dialog (with "View log") instead of closing the app.
- The toolbar hide/show arrow sits permanently in the top bar next to Undo/Redo.
- Freeze at selection: with whole row(s) selected the rows through the last selected row are frozen; with whole column(s), the columns through the last one; otherwise the rows above / columns left of the selected cell. Freeze/split can be undone.

## Universal undo / redo
- Before every user action (ribbon button, menu item, keyboard shortcut, floating toolbar, sheet-tab action) an automatic checkpoint is taken; whatever changes until the next action becomes one undo step. This covers cell edits, formatting, paste, sort, fill, merge, hide/show, widths, validation, conditional formats, pivots, charts, freeze/split, and sheet add / delete / rename / move / hide / colour / copy.
- Only changed cells are stored per step, so history is cheap. Menu > "Undo history size…" sets how many steps to keep (10 … 1000 or any number up to 5000, default 200; remembered).
- Sheets above 400,000 cells use explicit checkpoints only (comparing them on every tap would be slow).
- Menu > "History…" lists every step by name (newest first, then undone steps). Tapping a step undoes / redoes everything up to it. History lasts for the current session only.

## Find & Replace
- Home > Find / Replace, menu > "Find & replace…", Ctrl+F / Ctrl+H. A panel stays at the bottom, so the sheet above remains visible and scrollable.
- Find text, numbers and formulas; Next / Previous; Replace; Replace all; Find all (list of matches, tap to jump).
- Within: sheet, workbook (hidden sheets are skipped) or selection. Look in: formulas (content as typed) or values (as displayed). Order: by rows or by columns.
- Options: match case, match entire cell, wildcards (`*` any text, `?` one character, `~` escapes `*` `?` `~`).
- Replace works on the stored content; calculated values cannot be edited, locked cells on protected sheets are skipped (counted). Every replace is one undo step.

## Print and export
- Print tab: Print preview, Print… (system print dialog, active sheet / selection / whole workbook), Export PDF, Export CSV, Export picture (PNG), Page setup, Header & footer, print area, repeat rows / columns, page breaks.
- Page setup: paper, orientation, margins, scale, fit to one page wide, print area, rows/columns repeated on every page, header and footer (left / centre / right with &P &N &D &T &F &A), gridlines, row/column headings, centre on page.
- Pages follow Excel's order (down, then across) and honour manual page breaks. Fills, borders, fonts, alignment, wrapped text, merged cells, text running over empty cells, conditional formatting (fills, bars, colour scales, font style), sparklines and floating charts / slicers / timelines are drawn.
- Print areas, titles, headers/footers and print options are saved in the .xlsx (and read back from Excel files).
- CSV: comma / semicolon / tab, values as shown or formulas as typed, selection only, optional hidden rows/columns left out, optional UTF-8 BOM. Picture: selection or print area / all data, with or without gridlines and headings.

## Error handling (item 15)

- **Circular references:** `#CIRCULAR!` is shown, a warning dialog names the loop (e.g. `A3 → B3 → A3`) right after the edit, and Formulas > "Circular references" lists every cell in a loop.
- **Error values:** `#DIV/0! #VALUE! #REF! #NAME? #N/A #NUM! #NULL! #SPILL! #CALC! #ERROR!` – "Explain error" (or tap the status bar) says in plain words what it means and how to fix it; unknown function names get a "did you mean" hint; "Trace error" jumps to the cell the error comes from.
- **Error checking rules (green triangle):** formula error, circular reference, number stored as text, inconsistent formula, formula omitting adjacent cells, unlocked formula cell, formula referring to empty cells (off by default). Rules are switched in Formulas > "Error rules…". Formulas > "Error checking…" steps through all problems with Fix / Ignore / Next / Previous.
- **Friendly messages while typing:** a formula with a missing quote or bracket, unknown function or wrong argument count is explained before it is stored ("Edit" or "Enter anyway").
- Core: `ErrorCheck`, `FormulaCheck` (tested by T41); UI: `ErrorDialogs`, green marks in `SpreadsheetView`.

- Ignored errors are saved in the .xlsx (`<ignoredErrors>`, same as Excel) and read back; circular-reference paths also follow loops through large ranges.

- Crash-recovery drafts (saved when the app goes to the background with unsaved changes) are OFF by default; nothing is saved automatically. `Draft.setEnabled` switches them on.

## Protection (item 14)

- Protect sheet with optional password (Excel-compatible hash, so a password set in Excel is checked here and the other way round) and per-action permissions; Protect workbook (structure) with password; Lock/Unlock cells; Hide formulas (hidden formulas are not shown in the formula bar, and Find, Replace, Trace precedents and error messages do not reveal them). Review tab. Tested by T42.
- The password is a deterrent against accidental edits, not encryption (the Excel hash is weak by design).

## All Excel file types: open and save

OfficeLite Sheets now opens and writes every common spreadsheet type. Things a format cannot hold are skipped, never fatal.

| Type | Open | Save | Notes |
|---|---|---|---|
| .xlsx .xltx | yes | yes | full feature set |
| .xlsm .xltm | yes | yes | macros are kept byte-for-byte but never run |
| .xls (BIFF8, BIFF5 text) | yes | yes | 65536 rows x 256 columns; formulas, styles, merges, widths; no charts/pivots/pictures |
| .xlsb | yes | yes | experimental: tested against LibreOffice and the app's own reader only |
| .ods | yes | yes | values, formulas, styles, merges, widths |
| .csv .tsv | yes | yes | active sheet only, delimiter auto-detected on open |

The file type is detected from the content, not the extension. "Save as" asks for the type and shows a note after saving when something was skipped.
Core: `SheetFormats`, `OleReader/OleWriter`, `XlsReader/XlsWriter`, `PtgCompiler`, `XlsbReader/XlsbWriter`, `OdsReader/OdsWriter`.

## Quick toolbar, Format Painter, Flash Fill, Goal Seek, Consolidate, Scenarios, hyperlinks, shapes, spelling

- **One-hand quick toolbar** (appears on the selection): Cut, Copy, Paste, Values (paste values only), Special (paste special), Clear, Painter, Fill down, Sum, More. Painter copies the format; select the target cells and tap "Paint".
- **Flash Fill** (Data): type the result for one or two rows, run Flash Fill; the pattern (words, initials, before/after a delimiter, digits, case, constants) is learned from the cells to the left.
- **Goal Seek** (Data): finds the input value that makes a formula cell reach a target; Keep or Undo.
- **Consolidate** (Data): Sum/Count/Average/Max/Min/Product of ranges from several sheets, by position or by labels.
- **Scenarios** (Data): named sets of values for changing cells, show/update/delete, summary report on a new sheet. Saved in .xlsx.
- **Hyperlinks** (Charts tab, or long-press menu): web, mail, phone and "Sheet2!B5" links, drawn blue and underlined, saved in .xlsx. `HYPERLINK()` formula works. Only http, https, mailto and tel links are opened.
- **Shapes and text boxes** (Charts tab): rectangle, rounded, oval, triangle, line, arrow, text box; move, resize, long-press for text and colours. Saved in .xlsx as real drawing shapes.
- **Spelling** (Home): uses the phone's own spell checker (offline when the phone has the dictionary).

## Word: modern formats (step 1)

Word now opens and saves .docx, .docm, .dotx and .dotm. The type is read from the file; "Save as" asks for the type. Macros of .docm/.dotm are kept byte for byte but never run; saving a macro file as .docx/.dotx removes them (a message says so).

## Word module: all Word-related formats

Open and save (Save as type): .docx .docm .dotx .dotm, .doc .dot (Word 97-2003 binary), .odt .ott, .rtf, .txt/.text, .html/.htm, .mht/.mhtml, .xml (Word 2003 XML; Flat OPC is also read), .epub.
.pdf opens in a built-in viewer (PdfRenderer) with pen, highlighter and text notes; "Save annotated copy" writes a new PDF where the annotations are flattened into the pages.
The type is detected from the content, not only the extension. Macros are kept in docm/dotm and never run.
Checked here with LibreOffice and round-trip tests; Microsoft Word itself was not available, so binary .doc output is not confirmed in Word.
The Word model is still flat: pictures, headers/footers, real tables and page layout are not yet kept.

### Word: Home tab
Strikethrough, subscript, superscript, format painter, paste special (keep formatting / unformatted), indent in/out, multilevel lists (leading tabs become levels), sort paragraphs, show/hide paragraph marks, line spacing, paragraph shading and border, justify, styles gallery (Normal, Title, Subtitle, Heading 1-9, Quote, Intense Quote, List Paragraph), sentence/toggle case, select similar formatting.
Saved in .docx: strike, sub/superscript, indent, line spacing, shading, border, justify. Other formats keep what they can hold.
Underline styles (double, dotted, dashed, wavy, thick) are drawn by the editor and saved in .docx. Style names (Heading 1-9, Title, Quote ...) are saved as real Word styles with outline levels, so Word's navigation pane shows the headings.

### Word: Insert tab
Real tables (docx round trip: rows, columns, widths), Insert table dialog, quick tables (15-feeder report, list, schedule, shift log), text to table, table tools (rows, columns, column width), pictures (png/jpeg/gif, resized for the phone, saved in the file), shapes (drawn as pictures), hyperlinks (http, https, mailto, tel), page break, blank page, cover page, header, footer and page number (saved in .docx, printed in the PDF export), text box (bordered paragraph), drop cap, equations as text, symbols and icons.
Table cells are one line each (text that is longer than the cell pushes into the next column). Picture, table and link formatting is kept in .docx; other formats keep the text only.

## Word: limits fixed (Insert tab, round 2)
- Tables, pictures, hyperlinks, strike, sub/superscript and page breaks now also read and write in HTML, MHT, EPUB, ODT, RTF and Word 2003 XML (not only docx).
- Bookmarks, cross-references (internal links; Open link jumps) and comments (docx comments.xml) added. Other formats keep the text but not bookmarks/comments.
- Chart (column, bar, line, pie from a table or selected lines), SmartArt (process, list, cycle, hierarchy) and WordArt are drawn with Canvas and inserted as pictures (not editable objects).
- Draw table (drag a rectangle, swipe lines), table Auto-fit columns, icon grid from the phone's own fonts (hundreds of symbols/emoji), header and footer shown above/below the editor.
- Real limits that stay: paragraph Justify is not drawn in the editor (EditText, API 24), Select similar picks one range, no object selection; Word/Excel compatibility is checked with LibreOffice only.

## Word: Layout tab, shared touch, icon
- Layout tab: margins (presets and custom), orientation, page size (A4/A3/A5/Letter/Legal), columns, page/section break, line numbers, hyphenation, Paragraph dialog (left/right indent, first line/hanging, space before/after, line spacing), picture rotate/flip/crop/position, move up/down, selection pane. Page setup is saved in docx (sectPr, settings) and used by PDF export (columns, line numbers, margins, size).
- Page view: editor side margins now follow the page margins; Group pictures joins two pictures into one.
- Limits: right indent and columns are not drawn in the editor (EditText); pictures are in line with text (no floating wrap, no group/ungroup); one page setup for the whole document (section break starts a new page only).
- `util/PinchZoom` is shared by Word and Slides (text size by pinch); Sheets has its own cell zoom.
- App icon added (adaptive + legacy mipmaps).

## Print layout (View > Print layout)
Pages are laid out by `PageRenderer` (also used for PDF export): page size and margins, columns, right indents, justified paragraphs (Android 8+), line numbers, headers/footers and pictures that float left/right with text wrapped beside them (Layout > Wrap text; saved in docx as wp:anchor). The draft editor stays a plain text editor, so these show in Print layout and PDF, not while typing.

## Fix: white cell fill saved as "gray125" (black in MobiOffice)
A white fill (colour -1) matched the internal gray125 placeholder in XlsxWriter, so cells were written with fillId=1 (the reserved gray125 pattern) and some apps drew them black. Slots 0 and 1 are now reserved and never matched against real colours.

## Word: table fixes
- Typing below a table: the paragraph under a table no longer inherits the table (an invisible marker keeps it separate); Enter in an empty last row leaves the table; Table tools has "Type below the table" and "Turn this row into text".
- Tables wider than the editor are scaled to fit (no more cut-off at the right).
- Draw table has numbered steps (box, rows, columns, undo) and a live row x column count; Chart asks which numeric column to plot and inserts below the table; icon grid dialog has a fixed height.

## Word: Design tab
- **Themes** (25 named themes), **Colors** (12 palettes), **Fonts** (11 heading/body pairs): applied as direct formatting to headings (Title, Heading 1-9) and body text.
- **Effects**: paragraph spacing presets (Basic, Compact, Relaxed, Double, Book) or reset.
- **Watermark** (presets or custom text), **Page color**, **Page borders** (single, double, thick, dashed, dotted + colour): saved in DOCX (`w:background`, `w:pgBorders`, VML watermark in the header), drawn in Print layout and PDF export; the editor shows a light preview.

## Speed and export fixes
- Values-only sheet extract: formulas that give "" are written as empty cells (no empty text values).
- Switching sheets: reading, calculating and conditional-format preparation run on a worker thread behind the progress dialog (percent, stage text, spinning circle). Conditional-format results are cached per sheet.
- The background formula-graph build works in small slices and no longer reads unopened sheets on the UI thread.
- Word open: text, formatting and pictures are prepared off the UI thread with a progress dialog; large pictures are shrunk while decoding (JPEG uses less memory).

## Word: References tab
- **Table of contents:** Automatic Table 1 (page numbers + dotted leader), Automatic Table 2 (links only), Custom (levels 1-3, numbers, leader), Remove. Built from Heading 1-3; entries are links, saved with a right-aligned dotted tab (as Word does); page numbers come from the same layout as Print layout. **Update table** refreshes the table of contents, captions, notes, table of figures, bibliography and index.
- **Footnotes / endnotes:** saved as real footnotes/endnotes in DOCX (LibreOffice shows them at the page bottom / end). Print layout and PDF draw footnotes at the bottom of their page (the page text shrinks to make room) and endnotes as a list at the end; other formats get a numbered "Notes" list at the end. Next footnote, Show notes (edit/delete).
- **Citations:** sources are kept in the file (Word's bibliography part), styles APA / MLA / Chicago (Chicago inserts a footnote). Manage sources, Insert citation, Bibliography (insert/update, hanging indent).
- **Captions:** Figure / Table / Equation with automatic numbering, Table of figures, Cross-reference (links follow renumbering).
- **Index:** Mark entry (saved as a bookmark), Insert index (A-Z, page numbers), Update index.

## Error checking
- Green triangles appear only after **Check errors** (Review or Formulas tab): the whole sheet is scanned once with a progress dialog and the result is kept while the file is open. Nothing is checked while scrolling. Flagged cells are re-checked after edits; run it again to find new problems.

## Word: big documents
- All formatting spans are handed to the editor (and to Print layout) in one copy instead of one by one, which took quadratic time and left big files stuck at "Building the page". The progress dialog counts paragraphs, and the log (Menu > Log) records the time of each stage.

## App log
- **Log** button on the home screen (Share / Copy / Clear) covers the whole app: screens opened, open/save errors, crashes, and a line with the code location whenever the screen is stuck for more than 1.5 s.

## Word: Mailings tab
- **Envelopes / Labels**: made as a new document (the current one is left as it is). Envelope sizes DL, C5, No. 10; labels 8, 14, 24 or 30 per page.
- **Recipients**: type a new list, edit it, or use a CSV / Excel file (first row = column names). The last list is remembered on the phone.
- **Merge fields**: Address block, Greeting line, any column, and the rules If…Then…Else, Next Record, Skip Record If. Saved to .docx as Word MERGEFIELD fields.
- **Preview results**: page view, record by record, with Find.
- **Finish & merge**: individual documents, Print / save as PDF, or e-mail (opens the phone's mail app once per recipient, plain text).
- Fixed: opening an old `.xls` file could crash on Android 7 (used an Android 8 API).

## Sheet speed (from a phone log)
- Opening: formulas and conditional formats are calculated behind the loading dialog, and files with saved results are no longer recalculated just for being shown.
- Check errors: much faster on sheets with long formulas.
- Recalculation reads each large range once (many SUMIFS over the same columns).
- Hang reports in the log now show which part of the app started the slow work.

## Word: long documents on Android 7/8
- A long document no longer freezes for seconds while drawing: only the visible lines are drawn.
- Word count updates after a pause, and fewer undo steps are kept (20) for long documents.

## Word: zoom and loading
- Pinch zoom now scales everything in the editor (text of every size, pictures, indents, tables); also View > Zoom + / −. Applied when the fingers are lifted.
- Pinch zoom works in Print layout and in the mail merge preview.
- Normal text is drawn at the document's 11 pt scale (it was larger than the rest before).
- The progress dialog stays until the document is on screen.

## Word: page view and picture proportions
- Fixed: pictures were squashed in the editor (the height was not scaled like the width).
- A document opens page by page with a "page / total" counter and pinch zoom; Edit goes to the editor, Back closes the file.
- Only the pages on screen are drawn, so long documents stay light.
- A picture taller than the page is shrunk to fit it.
- Editor: a quick swipe now keeps gliding (fling); touching the screen stops it.

## Word: page view button, spell marks, smoother zoom
- "Page view" at the top of the editor goes back to the page view; "Edit" there returns to the editor.
- Fixed: leaving the app with a long document open froze it for 20 seconds (Android copied the whole text).
- Red spelling lines are off by default (Android marks most Hindi words); View > Spell check turns them on.
- Pinch zoom follows the fingers at once and is redrawn when they lift; page view keeps the same place.

## Word: editing on the page
- A document opens straight in the editor laid out like its page: same margins, text and pictures to scale, lines breaking as on paper, page boundaries marked and "Page x / y" in the status line.
- Pinch or View > Zoom + / − / Fit page; zooming a long document shows a "Zoom" dialog while it is set up again.
- "Page view" (top) remains the exact preview: columns, floating pictures, headers and footers.
- Fixed: paragraph marks and special underlines were drawn in the wrong place after scrolling.

## Word: view mode first, editor on separate sheets
- Opening a file shows the page view (Edit goes to the editor at the page you were on; Back closes the file).
- The editor now shows separate white sheets with space between them, top and bottom margins, header, footer and page number, like the page view.
- Page view pinch: the pinch is taken before scrolling can react, and the spot between the fingers stays put.

## Word: Review tab
- Proofing: offline Spelling & Grammar (SCOWL word list; Hindi is skipped), Thesaurus (WordNet), Word Count, proofing Language.
- Comments: new, delete, previous / next, show, highlight on/off.
- Tracking: Track Changes (saved as Word revisions), markup / final / original view, reviewing pane, accept / reject one or all.
- Compare and Combine with another document: differences become tracked changes.
- Protect: Restrict Editing (read only, comments only, tracked changes only, optional password) and password encryption
  of .docx files (AES-256, opens in MS Office).
- Word list and synonym data with their licence notices are in `app/src/main/assets`.

## Word: huge line gaps in edit mode
- Android carries a line-height change to the following lines of a paragraph; the page gap and line spacing now
  apply only where intended (edit mode, view mode and PDF).

## Sheet: first edit no longer waits for the other sheets
- Sheets not opened yet are read on a background thread shortly after opening; formula links are then built in small steps.
- Faster check for TODAY/NOW/RAND while loading.

## Sheet: only the shown sheet is calculated
- After an edit only the formulas of the edited sheet are calculated. Formulas on other sheets that depend on the
  change wait until that sheet is shown (with a progress dialog); sheets without related changes are not touched.
- Saving, printing, searching and tools that read other sheets calculate what is waiting first.
