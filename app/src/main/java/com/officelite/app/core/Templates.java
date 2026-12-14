package com.officelite.app.core;

/** Ready-made starting points for new spreadsheets, documents and presentations (all original). */
public final class Templates {

    private Templates() {
    }

    public static final String[] SHEET_NAMES = {"Blank", "Monthly budget", "Expense tracker", "Attendance sheet",
            "Marks / grade sheet", "Invoice"};
    public static final String[] DOC_NAMES = {"Blank", "Letter", "Meeting minutes", "Resume", "Essay outline",
            "Notice / circular"};
    public static final String[] SLIDE_NAMES = {"Blank", "Project pitch", "Lesson / training", "Monthly report"};

    // ------------------------------------------------------------ sheets

    private static void row(Sheet s, int r, String... values) {
        for (int c = 0; c < values.length; c++) {
            if (values[c] != null) s.setRawContent(r, c, values[c]);
        }
    }

    private static void header(Sheet s, int r, int c0, int c1) {
        for (int c = c0; c <= c1; c++) {
            Cell cell = s.get(r, c);
            cell.bold = true;
            cell.bgColor = 0xFFC8E6C9;
            cell.border = true;
            s.set(r, c, cell);
        }
    }

    private static void title(Sheet s, String text) {
        s.setRawContent(0, 0, text);
        Cell c = s.get(0, 0);
        c.bold = true;
        c.fontSize = 16;
        s.set(0, 0, c);
        s.rowHeights.put(0, 52f);
    }

    private static void money(Sheet s, int r0, int r1, int c) {
        for (int r = r0; r <= r1; r++) {
            Cell cell = s.get(r, c);
            cell.format = CellFormat.CURRENCY;
            s.set(r, c, cell);
        }
    }

    public static Workbook sheet(int index) {
        Workbook wb = new Workbook();
        Sheet s = wb.sheets.get(0);
        switch (index) {
            case 1: {
                s.name = "Budget";
                title(s, "Monthly budget");
                row(s, 2, "Category", "Planned", "Actual", "Difference");
                header(s, 2, 0, 3);
                String[] cats = {"Rent", "Food", "Transport", "Electricity", "Mobile / internet", "Education",
                        "Health", "Savings", "Other"};
                for (int i = 0; i < cats.length; i++) {
                    int r = 3 + i;
                    row(s, r, cats[i], "0", "0", "=B" + (r + 1) + "-C" + (r + 1));
                }
                int last = 2 + cats.length;
                int tot = last + 1;
                row(s, tot, "Total", "=SUM(B4:B" + (last + 1) + ")", "=SUM(C4:C" + (last + 1) + ")",
                        "=SUM(D4:D" + (last + 1) + ")");
                for (int c = 0; c < 4; c++) {
                    Cell cell = s.get(tot, c);
                    cell.bold = true;
                    s.set(tot, c, cell);
                }
                money(s, 3, tot, 1);
                money(s, 3, tot, 2);
                money(s, 3, tot, 3);
                s.colWidths.put(0, 150f);
                s.colWidths.put(1, 110f);
                s.colWidths.put(2, 110f);
                s.colWidths.put(3, 110f);
                break;
            }
            case 2: {
                s.name = "Expenses";
                title(s, "Expense tracker");
                row(s, 2, "Date", "Item", "Category", "Amount");
                header(s, 2, 0, 3);
                for (int r = 3; r < 33; r++) {
                    Cell d = s.get(r, 0);
                    d.format = CellFormat.DATE;
                    s.set(r, 0, d);
                    Cell a = s.get(r, 3);
                    a.format = CellFormat.CURRENCY;
                    s.set(r, 3, a);
                }
                row(s, 34, "Total", null, null, "=SUM(D4:D33)");
                Cell t = s.get(34, 3);
                t.bold = true;
                t.format = CellFormat.CURRENCY;
                s.set(34, 3, t);
                Cell tl = s.get(34, 0);
                tl.bold = true;
                s.set(34, 0, tl);
                s.colWidths.put(0, 110f);
                s.colWidths.put(1, 160f);
                s.colWidths.put(2, 120f);
                s.colWidths.put(3, 110f);
                break;
            }
            case 3: {
                s.name = "Attendance";
                title(s, "Attendance sheet  (P = present, A = absent)");
                String[] head = new String[9];
                head[0] = "Name";
                for (int d = 1; d <= 7; d++) head[d] = "Day " + d;
                head[8] = "Present";
                row(s, 2, head);
                header(s, 2, 0, 8);
                for (int r = 3; r < 23; r++) {
                    row(s, r, "Student " + (r - 2));
                    s.setRawContent(r, 8, "=COUNTIF(B" + (r + 1) + ":H" + (r + 1) + ",\"P\")");
                }
                s.colWidths.put(0, 140f);
                break;
            }
            case 4: {
                s.name = "Marks";
                title(s, "Marks / grade sheet");
                row(s, 2, "Name", "Maths", "Science", "English", "Total", "Percent", "Grade");
                header(s, 2, 0, 6);
                for (int r = 3; r < 23; r++) {
                    int n = r + 1;
                    row(s, r, "Student " + (r - 2), null, null, null, "=SUM(B" + n + ":D" + n + ")",
                            "=ROUND(E" + n + "/3,1)",
                            "=IF(F" + n + ">=75,\"A\",IF(F" + n + ">=60,\"B\",IF(F" + n + ">=40,\"C\",\"Fail\")))");
                }
                s.colWidths.put(0, 140f);
                break;
            }
            case 5: {
                s.name = "Invoice";
                title(s, "INVOICE");
                row(s, 2, "Bill to:", "Customer name");
                row(s, 3, "Date:", "");
                Cell d = s.get(3, 1);
                d.format = CellFormat.DATE;
                s.set(3, 1, d);
                row(s, 5, "Item", "Qty", "Rate", "Amount");
                header(s, 5, 0, 3);
                for (int r = 6; r < 16; r++) {
                    int n = r + 1;
                    row(s, r, null, null, null, "=B" + n + "*C" + n);
                }
                money(s, 6, 17, 2);
                money(s, 6, 17, 3);
                row(s, 16, "Subtotal", null, null, "=SUM(D7:D16)");
                row(s, 17, "GST %", "18", null, "=ROUND(D17*B18/100,2)");
                row(s, 18, "Total", null, null, "=D17+D18");
                for (int r = 16; r <= 18; r++) {
                    Cell cl = s.get(r, 0);
                    cl.bold = true;
                    s.set(r, 0, cl);
                    Cell cd = s.get(r, 3);
                    cd.bold = true;
                    cd.format = CellFormat.CURRENCY;
                    s.set(r, 3, cd);
                }
                s.colWidths.put(0, 200f);
                s.colWidths.put(1, 90f);
                s.colWidths.put(2, 100f);
                s.colWidths.put(3, 120f);
                break;
            }
            default:
        }
        return wb;
    }

    // --------------------------------------------------------- documents

    private static DocModel.Para para(DocModel m, String text, int size, boolean bold, int align) {
        DocModel.Para p = new DocModel.Para();
        p.align = align;
        DocModel.Run r = new DocModel.Run(text);
        r.sizePt = size;
        r.bold = bold;
        if (!text.isEmpty()) p.runs.add(r);
        m.paras.add(p);
        return p;
    }

    public static DocModel doc(int index) {
        DocModel m = new DocModel();
        m.paras.clear();
        switch (index) {
            case 1:
                para(m, "[Your name]", 12, true, DocModel.LEFT);
                para(m, "[Address line]", 11, false, DocModel.LEFT);
                para(m, "[Date]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "To,", 11, false, DocModel.LEFT);
                para(m, "[Recipient name and address]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Subject: [subject of the letter]", 11, true, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Dear Sir / Madam,", 11, false, DocModel.LEFT);
                para(m, "[Write the body of your letter here.]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Yours faithfully,", 11, false, DocModel.LEFT);
                para(m, "[Your name]", 11, false, DocModel.LEFT);
                break;
            case 2:
                para(m, "Meeting minutes", 20, true, DocModel.CENTER);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Date: [date]        Time: [time]        Venue: [place]", 11, false, DocModel.LEFT);
                para(m, "Attendees: [names]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Agenda", 14, true, DocModel.LEFT);
                para(m, "• [Agenda item 1]", 11, false, DocModel.LEFT);
                para(m, "• [Agenda item 2]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Discussion and decisions", 14, true, DocModel.LEFT);
                para(m, "[Notes]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Action items", 14, true, DocModel.LEFT);
                para(m, "1. [Task] – [owner] – [due date]", 11, false, DocModel.LEFT);
                break;
            case 3:
                para(m, "[Your name]", 24, true, DocModel.CENTER);
                para(m, "[Phone]  |  [Email]  |  [City]", 11, false, DocModel.CENTER);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Objective", 14, true, DocModel.LEFT);
                para(m, "[One or two lines about the job you want.]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Experience", 14, true, DocModel.LEFT);
                para(m, "• [Job title], [Company] ([years])", 11, false, DocModel.LEFT);
                para(m, "• [What you achieved]", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Education", 14, true, DocModel.LEFT);
                para(m, "• [Degree], [Institute] ([year])", 11, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Skills", 14, true, DocModel.LEFT);
                para(m, "• [Skill 1]  • [Skill 2]  • [Skill 3]", 11, false, DocModel.LEFT);
                break;
            case 4:
                para(m, "[Essay title]", 20, true, DocModel.CENTER);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "1. Introduction", 14, true, DocModel.LEFT);
                para(m, "[Hook, background and thesis statement]", 11, false, DocModel.LEFT);
                para(m, "2. Main point one", 14, true, DocModel.LEFT);
                para(m, "[Evidence and explanation]", 11, false, DocModel.LEFT);
                para(m, "3. Main point two", 14, true, DocModel.LEFT);
                para(m, "[Evidence and explanation]", 11, false, DocModel.LEFT);
                para(m, "4. Counter-argument", 14, true, DocModel.LEFT);
                para(m, "[Opposing view and your reply]", 11, false, DocModel.LEFT);
                para(m, "5. Conclusion", 14, true, DocModel.LEFT);
                para(m, "[Summary and closing thought]", 11, false, DocModel.LEFT);
                break;
            case 5:
                para(m, "[Organisation name]", 18, true, DocModel.CENTER);
                para(m, "NOTICE", 22, true, DocModel.CENTER);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Date: [date]", 11, false, DocModel.RIGHT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "Subject: [subject]", 12, true, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "[Write the notice here. Mention date, time and venue if there is an event.]", 12, false, DocModel.LEFT);
                para(m, "", 11, false, DocModel.LEFT);
                para(m, "[Name and designation]", 11, true, DocModel.RIGHT);
                break;
            default:
                m.paras.add(new DocModel.Para());
        }
        if (m.paras.isEmpty()) m.paras.add(new DocModel.Para());
        return m;
    }

    // ------------------------------------------------------------ slides

    private static void slide(Deck d, String title, String body, int theme) {
        Deck.Slide s = new Deck.Slide();
        s.title = title;
        s.body = body;
        s.applyTheme(theme);
        d.slides.add(s);
    }

    public static Deck deck(int index) {
        Deck d = new Deck(true);
        switch (index) {
            case 1:
                slide(d, "Project name", "Tagline or one-line summary\nPresented by [name]", 2);
                slide(d, "The problem", "What is not working today\nWho is affected\nWhy it matters now", 2);
                slide(d, "Our solution", "What we will build or do\nHow it is different\nWhat success looks like", 2);
                slide(d, "Plan and timeline", "Phase 1: [dates]\nPhase 2: [dates]\nPhase 3: [dates]", 2);
                slide(d, "Thank you", "Questions?\n[contact details]", 2);
                break;
            case 2:
                slide(d, "Lesson title", "Class / audience: [..]\nDuration: [..]", 3);
                slide(d, "Learning goals", "By the end you will be able to:\n  [Goal 1]\n  [Goal 2]", 3);
                slide(d, "Key ideas", "[Idea 1]\n[Idea 2]\n[Idea 3]", 3);
                slide(d, "Practice", "Activity or questions", 3);
                slide(d, "Summary", "What we learned\nHomework / next steps", 3);
                break;
            case 3:
                slide(d, "Monthly report", "[Month, year]\nPrepared by [name]", 0);
                slide(d, "Highlights", "[Achievement 1]\n[Achievement 2]\n[Achievement 3]", 0);
                slide(d, "Numbers", "Target: [..]\nActual: [..]\nChange from last month: [..]", 0);
                slide(d, "Issues and next steps", "Issue: [..]\nAction: [..]\nOwner and date: [..]", 0);
                break;
            default:
                d.slides.add(new Deck.Slide());
        }
        if (d.slides.isEmpty()) d.slides.add(new Deck.Slide());
        return d;
    }
}
