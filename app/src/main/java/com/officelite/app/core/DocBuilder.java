package com.officelite.app.core;

/** Small helper the text-based readers use to build a DocModel paragraph by paragraph. */
final class DocBuilder {
    final DocModel m = new DocModel();
    DocModel.Para cur;

    DocBuilder() {
        m.paras.clear();
    }

    DocModel.Para para(int align) {
        cur = new DocModel.Para();
        cur.align = align;
        m.paras.add(cur);
        return cur;
    }

    boolean hasOpenPara() {
        return cur != null;
    }

    void closePara() {
        cur = null;
    }

    /** Adds text with the given style to the current paragraph (a new one is started when none is open). */
    void text(String t, DocModel.Run style) {
        if (t == null || t.isEmpty()) return;
        if (cur == null) para(DocModel.LEFT);
        if (!cur.runs.isEmpty()) {
            DocModel.Run last = cur.runs.get(cur.runs.size() - 1);
            if (style == null ? last.sameStyle(new DocModel.Run()) : last.sameStyle(style)) {
                last.text += t;
                return;
            }
        }
        DocModel.Run r = style == null ? new DocModel.Run() : style.copyStyle();
        r.text = t;
        cur.runs.add(r);
    }

    DocModel done() {
        if (m.paras.isEmpty()) m.paras.add(new DocModel.Para());
        return m;
    }

    /** Last paragraph is empty and has no runs. */
    boolean curEmpty() {
        return cur != null && cur.runs.isEmpty();
    }
}
