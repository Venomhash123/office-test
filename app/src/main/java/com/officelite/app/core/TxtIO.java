package com.officelite.app.core;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Plain text (.txt, .text): encoding detection on open, UTF-8 on save. */
public final class TxtIO {
    private TxtIO() {
    }

    /** Decodes bytes: BOMs are honoured, valid UTF-8 is used, anything else is read as Windows-1252. */
    public static String decode(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, Charset.forName("windows-1252"));
        }
    }

    public static DocModel read(byte[] b) {
        return fromText(decode(b));
    }

    public static DocModel fromText(String t) {
        DocBuilder d = new DocBuilder();
        String[] lines = t.split("\r\n|\r|\n", -1);
        int n = lines.length;
        if (n > 1 && lines[n - 1].isEmpty()) n--; // trailing newline is not an extra paragraph
        for (int i = 0; i < n; i++) {
            d.para(DocModel.LEFT);
            d.text(lines[i], null);
        }
        return d.done();
    }

    public static byte[] write(DocModel m) {
        return plain(m).getBytes(StandardCharsets.UTF_8);
    }

    public static String plain(DocModel m) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < m.paras.size(); i++) {
            if (i > 0) sb.append("\r\n");
            sb.append(m.paras.get(i).text());
        }
        return sb.toString();
    }
}
