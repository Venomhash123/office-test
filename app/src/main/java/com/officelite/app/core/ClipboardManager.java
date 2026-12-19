package com.officelite.app.core;

import java.math.BigDecimal;

/**
 * In-app clipboard for cell ranges (carries formulas and styles, which the
 * system clipboard cannot). Supports copy, cut and Excel-style Paste Special:
 * All / Values / Formulas / Formats / Values+Formats / Link, plus the
 * Add/Subtract/Multiply/Divide operations, Skip blanks and Transpose.
 * Relative references in pasted formulas are shifted like Excel does.
 */
public class ClipboardManager {

    public enum PasteMode { ALL, VALUES_ONLY, FORMULAS_ONLY, FORMATS_ONLY, VALUES_AND_FORMATS, LINK }

    public enum Operation { NONE, ADD, SUBTRACT, MULTIPLY, DIVIDE }

    private Cell[][] buffer;
    private int rows, cols;
    private int originRow, originCol;
    private Sheet sourceSheet;
    private boolean cut;

    public boolean hasContent() {
        return buffer != null;
    }

    public int copiedRows() {
        return rows;
    }

    public int copiedCols() {
        return cols;
    }

    public boolean isCut() {
        return cut;
    }

    public void copyRange(Sheet sheet, int rowFrom, int colFrom, int rowTo, int colTo) {
        snapshot(sheet, rowFrom, colFrom, rowTo, colTo);
        cut = false;
    }

    public void cutRange(Sheet sheet, int rowFrom, int colFrom, int rowTo, int colTo) {
        snapshot(sheet, rowFrom, colFrom, rowTo, colTo);
        cut = true;
    }

    private void snapshot(Sheet sheet, int rowFrom, int colFrom, int rowTo, int colTo) {
        int r0 = Math.min(rowFrom, rowTo), r1 = Math.max(rowFrom, rowTo);
        int c0 = Math.min(colFrom, colTo), c1 = Math.max(colFrom, colTo);
        rows = r1 - r0 + 1;
        cols = c1 - c0 + 1;
        originRow = r0;
        originCol = c0;
        sourceSheet = sheet;
        buffer = new Cell[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                Cell snap = sheet.get(r0 + r, c0 + c).copy();
                if (snap.spillAnchor >= 0) { // a spilled value pastes as an ordinary value, not as part of the array
                    snap.spillAnchor = -1;
                    snap.rawContent = snap.error != null ? snap.error
                            : snap.isBool ? snap.computedText
                            : snap.isNumeric ? plain(snap.computedNumber) : snap.computedText;
                }
                snap.spillRows = 0;
                snap.spillCols = 0;
                buffer[r][c] = snap;
            }
        }
    }

    public void paste(Sheet sheet, int destRow, int destCol, PasteMode mode, boolean transpose) {
        paste(sheet, destRow, destCol, mode, transpose, Operation.NONE, false);
    }

    public void paste(Sheet sheet, int destRow, int destCol, PasteMode mode, boolean transpose,
                      Operation op, boolean skipBlanks) {
        if (buffer == null) return;
        boolean moving = cut && mode == PasteMode.ALL && op == Operation.NONE;
        if (moving) {
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    sourceSheet.set(originRow + r, originCol + c, null);
                }
            }
        }
        int outRows = transpose ? cols : rows;
        int outCols = transpose ? rows : cols;

        for (int r = 0; r < outRows; r++) {
            for (int c = 0; c < outCols; c++) {
                int sr = transpose ? c : r;
                int sc = transpose ? r : c;
                Cell src = buffer[sr][sc];
                int tr = destRow + r, tc = destCol + c;
                if (tr < 0 || tc < 0 || tr >= sheet.rowCount || tc >= sheet.colCount) continue;
                if (skipBlanks && src.isEmpty()) continue;

                int srcAbsRow = originRow + sr, srcAbsCol = originCol + sc;
                Cell dest = sheet.get(tr, tc);

                if (op != Operation.NONE) {
                    applyOperation(sheet, tr, tc, dest, src, op);
                    continue;
                }

                switch (mode) {
                    case ALL: {
                        Cell n = src.copy();
                        if (n.isFormula() && !moving) {
                            String shifted = FormulaShifter.shift(n.rawContent, tr - srcAbsRow, tc - srcAbsCol);
                            if (!shifted.equals(n.rawContent)) n.importedCache = null;
                            n.rawContent = shifted;
                        }
                        sheet.set(tr, tc, n);
                        break;
                    }
                    case VALUES_ONLY:
                        dest.rawContent = valueText(src);
                        dest.importedCache = null;
                        sheet.set(tr, tc, dest);
                        break;
                    case VALUES_AND_FORMATS:
                        dest.rawContent = valueText(src);
                        dest.importedCache = null;
                        dest.copyStyleFrom(src);
                        sheet.set(tr, tc, dest);
                        break;
                    case FORMULAS_ONLY:
                        dest.rawContent = src.isFormula()
                                ? FormulaShifter.shift(src.rawContent, tr - srcAbsRow, tc - srcAbsCol)
                                : src.rawContent;
                        dest.importedCache = null;
                        sheet.set(tr, tc, dest);
                        break;
                    case FORMATS_ONLY:
                        dest.copyStyleFrom(src);
                        sheet.set(tr, tc, dest);
                        break;
                    case LINK: {
                        String prefix = sourceSheet == sheet ? "" : Workbook.refPrefix(sourceSheet);
                        dest.rawContent = "=" + prefix + Sheet.cellRef(srcAbsRow, srcAbsCol);
                        dest.importedCache = null;
                        sheet.set(tr, tc, dest);
                        break;
                    }
                }
            }
        }
        boolean withFormats = op == Operation.NONE && (mode == PasteMode.ALL || mode == PasteMode.FORMATS_ONLY
                || mode == PasteMode.VALUES_AND_FORMATS);
        if (withFormats && (!sourceSheet.condRules.isEmpty() || !sheet.condRules.isEmpty())) {
            CondRule.copyRules(sourceSheet, originRow, originCol, rows, cols, sheet, destRow, destCol, transpose,
                    moving);
            sheet.touch();
        }
        if (moving) {
            buffer = null;
            cut = false;
        }
    }

    private void applyOperation(Sheet sheet, int tr, int tc, Cell dest, Cell src, Operation op) {
        if (!src.isNumeric || src.error != null || dest.isEmpty()) return;
        char sym = op == Operation.ADD ? '+' : op == Operation.SUBTRACT ? '-' : op == Operation.MULTIPLY ? '*' : '/';
        String operand = plain(src.computedNumber);
        if (dest.isFormula()) {
            dest.rawContent = "=(" + dest.rawContent.substring(1) + ")" + sym + "(" + operand + ")";
            dest.importedCache = null;
            sheet.set(tr, tc, dest);
            return;
        }
        if (!dest.isNumeric || dest.error != null) return;
        double a = dest.computedNumber, b = src.computedNumber, res;
        switch (op) {
            case ADD: res = a + b; break;
            case SUBTRACT: res = a - b; break;
            case MULTIPLY: res = a * b; break;
            default:
                if (b == 0) {
                    dest.rawContent = "#DIV/0!";
                    sheet.set(tr, tc, dest);
                    return;
                }
                res = a / b;
        }
        dest.rawContent = plain(res);
        sheet.set(tr, tc, dest);
    }

    /** The value a cell shows, as pasteable literal text (numbers at full precision). */
    static String valueText(Cell src) {
        if (src.error != null) return src.error;
        if (src.isFormula()) return src.isNumeric ? plain(src.computedNumber) : src.computedText;
        return src.rawContent;
    }

    public static String plain(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        return BigDecimal.valueOf(v).toPlainString();
    }
}
