package com.officelite.app.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * One entry point for every spreadsheet file type: tells them apart by their content (the file name is only a hint),
 * opens them and writes them. Whatever a format cannot hold is skipped, and the file still opens or saves.
 */
public final class SheetFormats {
    private SheetFormats() {
    }

    public enum Type {
        XLSX("xlsx", "Excel workbook (.xlsx)"), XLSM("xlsm", "Excel macro-enabled workbook (.xlsm)"), XLTX("xltx", "Excel template (.xltx)"),
        XLTM("xltm", "Excel macro-enabled template (.xltm)"), XLS("xls", "Excel 97-2003 workbook (.xls)"), XLSB("xlsb", "Excel binary workbook (.xlsb)"),
        ODS("ods", "OpenDocument spreadsheet (.ods)"), CSV("csv", "CSV (comma separated)"), TSV("tsv", "Tab separated text (.tsv)"), UNKNOWN("", "");
        public final String ext, label;

        Type(String ext, String label) {
            this.ext = ext;
            this.label = label;
        }
    }

    /** The type that the extension suggests. */
    public static Type byName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        String e = dot < 0 ? "" : n.substring(dot + 1);
        switch (e) {
            case "xlsx": return Type.XLSX;
            case "xlsm": return Type.XLSM;
            case "xltx": return Type.XLTX;
            case "xltm": return Type.XLTM;
            case "xls": case "xlt": case "xlw": case "xla": return Type.XLS;
            case "xlsb": return Type.XLSB;
            case "ods": case "ots": return Type.ODS;
            case "csv": return Type.CSV;
            case "tsv": case "tab": case "txt": return Type.TSV;
            default: return Type.UNKNOWN;
        }
    }

    public static boolean isSpreadsheetName(String name) {
        return byName(name) != Type.UNKNOWN;
    }

    /** Decides from the first bytes and zip entries; falls back to the name. */
    public static Type sniff(File f, String name) throws IOException {
        byte[] head = new byte[8];
        int n;
        try (InputStream in = new java.io.FileInputStream(f)) {
            n = in.read(head);
        }
        if (n >= 8 && OleReader.isOle(head)) return Type.XLS;
        if (n >= 4 && head[0] == 'P' && head[1] == 'K') {
            try (ZipFile zf = new ZipFile(f)) {
                if (zf.getEntry("xl/workbook.xml") != null) {
                    Type t = byName(name);
                    return t == Type.XLSM || t == Type.XLTX || t == Type.XLTM ? t : zf.getEntry("xl/vbaProject.bin") != null ? Type.XLSM : Type.XLSX;
                }
                if (zf.getEntry("xl/workbook.bin") != null) return Type.XLSB;
                if (zf.getEntry("content.xml") != null) return Type.ODS;
            }
            return Type.UNKNOWN;
        }
        Type t = byName(name);
        return t == Type.CSV || t == Type.TSV ? t : Type.CSV; // anything else readable is treated as delimited text
    }

    /** Opens any supported file. The reader keeps its progress reporting and lazy loading for .xlsx-style files. */
    public static Workbook read(InputStream in, long total, String name, XlsxReader rd) throws IOException {
        File tmp = rd.spool(in, total);
        boolean keep = false;
        try {
            Type t = sniff(tmp, name);
            Workbook wb;
            switch (t) {
                case XLS: {
                    rd.progress(40, "Reading .xls");
                    // java.nio.file is Android 8+, so the file is read the old way
                    byte[] all = new byte[(int) tmp.length()];
                    try (java.io.DataInputStream di = new java.io.DataInputStream(new java.io.FileInputStream(tmp))) {
                        di.readFully(all);
                    }
                    wb = new XlsReader().read(all);
                    break;
                }
                case XLSB:
                    rd.progress(40, "Reading .xlsb");
                    wb = new XlsbReader().read(tmp);
                    break;
                case ODS:
                    rd.progress(40, "Reading .ods");
                    wb = new OdsReader().read(tmp);
                    break;
                case CSV: case TSV: case UNKNOWN: {
                    rd.progress(40, "Reading text");
                    try (java.io.Reader r = new java.io.InputStreamReader(new java.io.FileInputStream(tmp), "UTF-8")) {
                        wb = CsvIO.read(r, t == Type.TSV ? '\t' : (char) 0, nameBase(name));
                    }
                    t = t == Type.UNKNOWN ? Type.CSV : t;
                    break;
                }
                default:
                    keep = true; // XlsxReader owns the temp file now (lazy sheets read from it)
                    wb = rd.readOwned(tmp);
            }
            wb.sourceType = t;
            return wb;
        } finally {
            if (!keep) tmp.delete();
        }
    }

    private static String nameBase(String name) {
        if (name == null) return "Sheet1";
        int dot = name.lastIndexOf('.');
        String b = dot > 0 ? name.substring(0, dot) : name;
        return b.isEmpty() ? "Sheet1" : (b.length() > 31 ? b.substring(0, 31) : b);
    }

    /** Writes the workbook in the chosen format; active is the sheet used for the one-sheet text formats. */
    public static void write(Workbook wb, Type t, Sheet active, OutputStream out) throws IOException {
        switch (t) {
            case XLSM: case XLTX: case XLTM: case XLSX: {
                XlsxWriter w = new XlsxWriter();
                w.variant = t.ext;
                w.write(wb, out, false);
                break;
            }
            case ODS:
                new OdsWriter().write(wb, out);
                break;
            case XLS:
                new XlsWriter().write(wb, out);
                break;
            case XLSB:
                new XlsbWriter().write(wb, out);
                break;
            case CSV: case TSV: {
                java.io.Writer w = new java.io.OutputStreamWriter(out, "UTF-8");
                w.write('\uFEFF');
                CsvIO.write(active == null ? wb.sheets.get(0) : active, null, t == Type.TSV ? '\t' : ',', true, false, w);
                w.flush();
                break;
            }
            default:
                throw new IOException("Cannot write this format");
        }
    }
}
