# OfficeLite Sheets (Excel module) - map and integration

## Where the code is
Package `com.officelite.app`, native Java, minSdk 24, no third-party libraries (only appcompat, material, documentfile, activity).

| Part | Folder | Contents |
|---|---|---|
| Engine (pure Java, no Android) | `core/` | `Sheet`, `Cell`, `Workbook`, `FormulaEngine`/`FormulaParser`/`FunctionCatalog`, `CondFormat`, `Pivot*`, `Chart*`, `FindReplace`, `PageSetup`, `CsvIO`, `ErrorCheck`, `FormulaCheck`, `UndoManager`, `XlsxReader`, `XlsxWriter` |
| Screens and drawing | `sheet/` | `SheetActivity` (ribbon, formula bar, status bar), `SpreadsheetView` (Canvas grid, touch), `*Dialogs`, `PrintRender`, `FindDialog` |
| Helpers | `util/` | `LoadDialog`, `AppLog`, `LogDialog`, `Draft` |

Feature to code: grid/formatting/touch `SpreadsheetView`; formulas `core/Formula*`; data tools `DataDialogs`+`core/Data*`; pivots/charts `core/Pivot*`,`Chart*`; protection/views `ViewDialogs`; find `FindReplace`+`FindDialog`; print/export `PrintDialogs`,`PrintRender`,`CsvIO`; errors `ErrorCheck`,`FormulaCheck`,`ErrorDialogs`.

## Heavy-file optimisation
- Cells are created lazily and styles are shared (interned `CellStyle`), so empty or default cells cost no memory.
- `XlsxReader` streams the XML with its own `FastXml` parser and reports progress to `LoadDialog`.
- Only the visible cells are drawn (Canvas, no per-cell views); conditional-format and error-check results are cached per `sheet.version()`.
- Recalculation after an edit touches only the edited cell and its dependents.
- Undo stores only changed cells and switches off automatic steps above 400k cells.
Tested here with a 4.8M-cell file (core only; phone speed is measured on the device).

## Touch gestures (`SpreadsheetView`)
Tap select; double tap / formula bar edit; drag select (press-and-hold starts range drag); row/column header tap and drag select whole rows/columns; fill handle; pinch zoom; two-finger pan is ignored by the editor; fling scroll; freeze/split panes.

## Integrating into the main app
1. Copy `core/`, `sheet/`, `util/`, `res/` (layouts `activity_sheet`, drawables, strings, menu) into your module under the same package, or change the package names.
2. Dependencies (app/build.gradle): `appcompat:1.6.1`, `material:1.11.0`, `documentfile:1.0.1`, `activity:1.8.0`. Java 8 language level, minSdk 24.
3. Manifest, no permissions needed (no INTERNET):
```xml
<activity android:name=".sheet.SheetActivity" android:exported="false"
    android:configChanges="orientation|screenSize|keyboardHidden|screenLayout|smallestScreenSize"
    android:windowSoftInputMode="adjustResize"/>
```
Register `OfficeApp` as `android:name` of `<application>` if you want the crash log (`util/AppLog`).
4. Start it from your code:
```java
startActivity(new Intent(this, SheetActivity.class));                       // new blank workbook
startActivity(new Intent(this, SheetActivity.class).setData(uri));          // open .xlsx / .csv (grant read permission)
startActivity(new Intent(this, SheetActivity.class).putExtra(SheetActivity.EXTRA_TEMPLATE, 1)); // template
```
5. Use the engine without UI: `Workbook wb = new XlsxReader().read(inputStream); new FormulaEngine().recalculate(wb); new XlsxWriter().write(wb, out, false);`
6. Not included: .xls (old binary) files - re-save as .xlsx first.


## File formats

`core/SheetFormats` is the single entry point: `SheetFormats.read(in, total, name, xlsxReader)` sniffs the content (OLE = .xls, zip with `xl/workbook.xml` = xlsx family, `xl/workbook.bin` = .xlsb, `content.xml` = .ods, else csv/tsv) and `SheetFormats.write(workbook, type, activeSheet, out)` writes any of xlsx, xlsm, xltx, xltm, xls, xlsb, ods, csv, tsv. Integration: call these two instead of `XlsxReader.read`/`XlsxWriter.write` (see `SheetActivity.loadUri` and `startSave`). Limits: .xls is 65536x256; .xlsb is experimental; csv/tsv keep the active sheet only; macros are preserved for .xlsm but never run.


## Tools added later

Core (pure Java, tested): `FlashFill`, `GoalSeek`, `Consolidate`, `Scenario`, `CellLink`, `RefText`; `FloatObj.SHAPE` for shapes. UI: `sheet/ToolDialogs` (all dialogs except spelling), `sheet/SpellDialogs` (Android spell checker), the 2-row quick toolbar in `SpreadsheetView` (`TB_*` constants) and its handlers in `SheetActivity.onToolbarAction`. Hyperlinks and scenarios are written to `<hyperlinks>` / `<scenarios>` of the sheet XML; shapes to the sheet drawing. Known gaps: links and scenarios are not written to .xls/.xlsb/.ods; shapes are not written to .ods.
