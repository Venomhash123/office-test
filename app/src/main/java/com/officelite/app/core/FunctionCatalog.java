package com.officelite.app.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Names, signatures and descriptions of every function: feeds AutoComplete and the Function Wizard. */
public final class FunctionCatalog {
    private FunctionCatalog() {
    }

    public static final class Info {
        public final String name, category, signature, description;
        public final String[] args;
        public final int minArgs;

        Info(String category, String name, String signature, String description) {
            this.name = name;
            this.category = category;
            this.signature = signature;
            this.description = description;
            String inner = signature.substring(signature.indexOf('(') + 1, signature.lastIndexOf(')'));
            List<String> a = new ArrayList<>();
            int min = 0;
            for (String p : inner.split(",")) {
                p = p.trim();
                if (p.isEmpty()) continue;
                boolean opt = p.startsWith("[");
                p = p.replace("[", "").replace("]", "").trim();
                if (!opt && !p.equals("...")) min++;
                if (!p.isEmpty()) a.add(p);
            }
            this.args = a.toArray(new String[0]);
            this.minArgs = min;
        }
    }

    public static final String[] CATEGORIES = {"Math", "Statistical", "Logical", "Lookup", "Text", "Date & Time",
            "Array", "Advanced", "Information"};

    private static final String[] DATA = {
        "Math|SUM|SUM(number1, [number2], ...)|Adds all the numbers in the arguments",
        "Math|PRODUCT|PRODUCT(number1, [number2], ...)|Multiplies all the numbers",
        "Math|SUMSQ|SUMSQ(number1, [number2], ...)|Sum of the squares",
        "Math|SUMPRODUCT|SUMPRODUCT(array1, [array2], ...)|Multiplies arrays element by element and adds the results",
        "Math|SUBTOTAL|SUBTOTAL(function_num, ref1, ...)|Aggregate (1 AVERAGE, 2 COUNT, 3 COUNTA, 4 MAX, 5 MIN, 6 PRODUCT, 9 SUM ...)",
        "Math|ABS|ABS(number)|Absolute value",
        "Math|SIGN|SIGN(number)|-1, 0 or 1 for the sign of a number",
        "Math|SQRT|SQRT(number)|Square root",
        "Math|POWER|POWER(number, power)|Number raised to a power",
        "Math|MOD|MOD(number, divisor)|Remainder after division (sign of the divisor)",
        "Math|QUOTIENT|QUOTIENT(numerator, denominator)|Integer part of a division",
        "Math|INT|INT(number)|Rounds down to the nearest integer",
        "Math|ROUND|ROUND(number, digits)|Rounds to a number of digits (half away from zero)",
        "Math|ROUNDUP|ROUNDUP(number, digits)|Rounds away from zero",
        "Math|ROUNDDOWN|ROUNDDOWN(number, digits)|Rounds toward zero",
        "Math|TRUNC|TRUNC(number, [digits])|Cuts off the decimals",
        "Math|CEILING|CEILING(number, [significance])|Rounds up to a multiple of significance",
        "Math|FLOOR|FLOOR(number, [significance])|Rounds down to a multiple of significance",
        "Math|CEILING.MATH|CEILING.MATH(number, [significance])|Rounds up to a multiple of significance",
        "Math|FLOOR.MATH|FLOOR.MATH(number, [significance])|Rounds down to a multiple of significance",
        "Math|MROUND|MROUND(number, multiple)|Rounds to the nearest multiple",
        "Math|EVEN|EVEN(number)|Rounds away from zero to the next even integer",
        "Math|ODD|ODD(number)|Rounds away from zero to the next odd integer",
        "Math|FACT|FACT(number)|Factorial",
        "Math|COMBIN|COMBIN(n, k)|Number of combinations",
        "Math|PERMUT|PERMUT(n, k)|Number of permutations",
        "Math|GCD|GCD(number1, [number2], ...)|Greatest common divisor",
        "Math|LCM|LCM(number1, [number2], ...)|Least common multiple",
        "Math|EXP|EXP(number)|e raised to a power",
        "Math|LN|LN(number)|Natural logarithm",
        "Math|LOG|LOG(number, [base])|Logarithm (base 10 by default)",
        "Math|LOG10|LOG10(number)|Base-10 logarithm",
        "Math|PI|PI()|The number pi",
        "Math|SIN|SIN(angle)|Sine (radians)",
        "Math|COS|COS(angle)|Cosine (radians)",
        "Math|TAN|TAN(angle)|Tangent (radians)",
        "Math|ASIN|ASIN(number)|Arcsine",
        "Math|ACOS|ACOS(number)|Arccosine",
        "Math|ATAN|ATAN(number)|Arctangent",
        "Math|ATAN2|ATAN2(x, y)|Arctangent from x and y",
        "Math|SINH|SINH(number)|Hyperbolic sine",
        "Math|COSH|COSH(number)|Hyperbolic cosine",
        "Math|TANH|TANH(number)|Hyperbolic tangent",
        "Math|DEGREES|DEGREES(angle)|Radians to degrees",
        "Math|RADIANS|RADIANS(angle)|Degrees to radians",
        "Math|RAND|RAND()|Random number between 0 and 1",
        "Math|RANDBETWEEN|RANDBETWEEN(bottom, top)|Random integer between two numbers",
        "Statistical|AVERAGE|AVERAGE(number1, [number2], ...)|Average of the numbers",
        "Statistical|MIN|MIN(number1, [number2], ...)|Smallest number",
        "Statistical|MAX|MAX(number1, [number2], ...)|Largest number",
        "Statistical|COUNT|COUNT(value1, [value2], ...)|Counts cells that contain numbers",
        "Statistical|COUNTA|COUNTA(value1, [value2], ...)|Counts cells that are not empty",
        "Statistical|COUNTBLANK|COUNTBLANK(range)|Counts empty cells",
        "Statistical|MEDIAN|MEDIAN(number1, [number2], ...)|Middle value",
        "Statistical|MODE|MODE(number1, [number2], ...)|Most frequent value",
        "Statistical|MODE.SNGL|MODE.SNGL(number1, [number2], ...)|Most frequent value",
        "Statistical|STDEV|STDEV(number1, [number2], ...)|Standard deviation of a sample",
        "Statistical|STDEV.S|STDEV.S(number1, [number2], ...)|Standard deviation of a sample",
        "Statistical|STDEVP|STDEVP(number1, [number2], ...)|Standard deviation of a population",
        "Statistical|STDEV.P|STDEV.P(number1, [number2], ...)|Standard deviation of a population",
        "Statistical|VAR|VAR(number1, [number2], ...)|Variance of a sample",
        "Statistical|VAR.S|VAR.S(number1, [number2], ...)|Variance of a sample",
        "Statistical|VARP|VARP(number1, [number2], ...)|Variance of a population",
        "Statistical|VAR.P|VAR.P(number1, [number2], ...)|Variance of a population",
        "Statistical|LARGE|LARGE(array, k)|k-th largest value",
        "Statistical|SMALL|SMALL(array, k)|k-th smallest value",
        "Statistical|RANK|RANK(number, ref, [order])|Rank of a number in a list",
        "Statistical|RANK.EQ|RANK.EQ(number, ref, [order])|Rank of a number (ties share the top rank)",
        "Statistical|RANK.AVG|RANK.AVG(number, ref, [order])|Rank of a number (ties get the average rank)",
        "Statistical|PERCENTILE|PERCENTILE(array, k)|k-th percentile (0..1)",
        "Statistical|PERCENTILE.INC|PERCENTILE.INC(array, k)|k-th percentile (0..1)",
        "Statistical|QUARTILE|QUARTILE(array, quart)|Quartile (0..4)",
        "Statistical|QUARTILE.INC|QUARTILE.INC(array, quart)|Quartile (0..4)",
        "Statistical|COUNTIF|COUNTIF(range, criteria)|Counts cells that meet a condition",
        "Statistical|COUNTIFS|COUNTIFS(range1, criteria1, [range2, criteria2], ...)|Counts cells that meet all conditions",
        "Statistical|SUMIF|SUMIF(range, criteria, [sum_range])|Adds cells that meet a condition",
        "Statistical|SUMIFS|SUMIFS(sum_range, range1, criteria1, [range2, criteria2], ...)|Adds cells that meet all conditions",
        "Statistical|AVERAGEIF|AVERAGEIF(range, criteria, [average_range])|Average of cells that meet a condition",
        "Statistical|AVERAGEIFS|AVERAGEIFS(average_range, range1, criteria1, [range2, criteria2], ...)|Average of cells that meet all conditions",
        "Statistical|MAXIFS|MAXIFS(max_range, range1, criteria1, [range2, criteria2], ...)|Largest value that meets all conditions",
        "Statistical|MINIFS|MINIFS(min_range, range1, criteria1, [range2, criteria2], ...)|Smallest value that meets all conditions",
        "Logical|IF|IF(logical_test, value_if_true, [value_if_false])|Returns one value if a test is true, another if false",
        "Logical|IFS|IFS(test1, value1, [test2, value2], ...)|First value whose test is true",
        "Logical|SWITCH|SWITCH(expression, value1, result1, [value2, result2], ..., [default])|Matches a value against a list",
        "Logical|IFERROR|IFERROR(value, value_if_error)|Value, or an alternative if it is an error",
        "Logical|IFNA|IFNA(value, value_if_na)|Value, or an alternative if it is #N/A",
        "Logical|AND|AND(logical1, [logical2], ...)|TRUE if all arguments are true",
        "Logical|OR|OR(logical1, [logical2], ...)|TRUE if any argument is true",
        "Logical|XOR|XOR(logical1, [logical2], ...)|TRUE if an odd number of arguments are true",
        "Logical|NOT|NOT(logical)|Reverses TRUE and FALSE",
        "Logical|TRUE|TRUE()|The value TRUE",
        "Logical|FALSE|FALSE()|The value FALSE",
        "Logical|CHOOSE|CHOOSE(index_num, value1, [value2], ...)|Picks a value by position",
        "Lookup|VLOOKUP|VLOOKUP(lookup_value, table_array, col_index_num, [range_lookup])|Looks in the first column and returns a value from another column",
        "Lookup|HLOOKUP|HLOOKUP(lookup_value, table_array, row_index_num, [range_lookup])|Looks in the first row and returns a value from another row",
        "Lookup|XLOOKUP|XLOOKUP(lookup_value, lookup_array, return_array, [if_not_found], [match_mode], [search_mode])|Finds a value and returns the matching item",
        "Lookup|LOOKUP|LOOKUP(lookup_value, lookup_vector, [result_vector])|Looks up a value in a sorted vector",
        "Lookup|MATCH|MATCH(lookup_value, lookup_array, [match_type])|Position of a value in a list",
        "Lookup|XMATCH|XMATCH(lookup_value, lookup_array, [match_mode], [search_mode])|Position of a value in a list",
        "Lookup|INDEX|INDEX(array, row_num, [column_num])|Value or reference at a position",
        "Lookup|INDIRECT|INDIRECT(ref_text, [a1])|Reference given as text",
        "Lookup|OFFSET|OFFSET(reference, rows, cols, [height], [width])|Reference shifted from a start cell",
        "Lookup|ROW|ROW([reference])|Row number",
        "Lookup|COLUMN|COLUMN([reference])|Column number",
        "Lookup|ROWS|ROWS(array)|Number of rows",
        "Lookup|COLUMNS|COLUMNS(array)|Number of columns",
        "Lookup|ADDRESS|ADDRESS(row_num, column_num, [abs_num], [a1], [sheet_text])|Cell address as text",
        "Text|CONCAT|CONCAT(text1, [text2], ...)|Joins text (ranges allowed)",
        "Text|CONCATENATE|CONCATENATE(text1, [text2], ...)|Joins text",
        "Text|TEXTJOIN|TEXTJOIN(delimiter, ignore_empty, text1, [text2], ...)|Joins text with a delimiter",
        "Text|LEFT|LEFT(text, [num_chars])|First characters",
        "Text|RIGHT|RIGHT(text, [num_chars])|Last characters",
        "Text|MID|MID(text, start_num, num_chars)|Characters from the middle",
        "Text|LEN|LEN(text)|Number of characters",
        "Text|FIND|FIND(find_text, within_text, [start_num])|Position of text (case-sensitive)",
        "Text|SEARCH|SEARCH(find_text, within_text, [start_num])|Position of text (case-insensitive, wildcards)",
        "Text|SUBSTITUTE|SUBSTITUTE(text, old_text, new_text, [instance_num])|Replaces text by content",
        "Text|REPLACE|REPLACE(old_text, start_num, num_chars, new_text)|Replaces text by position",
        "Text|TRIM|TRIM(text)|Removes extra spaces",
        "Text|CLEAN|CLEAN(text)|Removes non-printing characters",
        "Text|UPPER|UPPER(text)|Upper case",
        "Text|LOWER|LOWER(text)|Lower case",
        "Text|PROPER|PROPER(text)|Capitalises each word",
        "Text|TEXT|TEXT(value, format_text)|Formats a number as text",
        "Text|VALUE|VALUE(text)|Text to number",
        "Text|NUMBERVALUE|NUMBERVALUE(text, [decimal_separator], [group_separator])|Text to number, locale independent",
        "Text|EXACT|EXACT(text1, text2)|TRUE if two texts are identical (case-sensitive)",
        "Text|REPT|REPT(text, number_times)|Repeats text",
        "Text|CHAR|CHAR(number)|Character from a code",
        "Text|CODE|CODE(text)|Code of the first character",
        "Text|UNICHAR|UNICHAR(number)|Unicode character",
        "Text|UNICODE|UNICODE(text)|Unicode code of the first character",
        "Text|TEXTBEFORE|TEXTBEFORE(text, delimiter, [instance_num])|Text before a delimiter",
        "Text|TEXTAFTER|TEXTAFTER(text, delimiter, [instance_num])|Text after a delimiter",
        "Text|DOLLAR|DOLLAR(number, [decimals])|Number as currency text",
        "Text|FIXED|FIXED(number, [decimals], [no_commas])|Number as text with fixed decimals",
        "Date & Time|TODAY|TODAY()|Today's date",
        "Date & Time|NOW|NOW()|Current date and time",
        "Date & Time|DATE|DATE(year, month, day)|Date from parts",
        "Date & Time|TIME|TIME(hour, minute, second)|Time from parts",
        "Date & Time|YEAR|YEAR(serial_number)|Year of a date",
        "Date & Time|MONTH|MONTH(serial_number)|Month of a date",
        "Date & Time|DAY|DAY(serial_number)|Day of a date",
        "Date & Time|HOUR|HOUR(serial_number)|Hour of a time",
        "Date & Time|MINUTE|MINUTE(serial_number)|Minute of a time",
        "Date & Time|SECOND|SECOND(serial_number)|Second of a time",
        "Date & Time|WEEKDAY|WEEKDAY(serial_number, [return_type])|Day of the week",
        "Date & Time|WEEKNUM|WEEKNUM(serial_number, [return_type])|Week number of the year",
        "Date & Time|ISOWEEKNUM|ISOWEEKNUM(date)|ISO week number",
        "Date & Time|DATEVALUE|DATEVALUE(date_text)|Date text to serial number",
        "Date & Time|TIMEVALUE|TIMEVALUE(time_text)|Time text to serial number",
        "Date & Time|DATEDIF|DATEDIF(start_date, end_date, unit)|Difference in Y, M, D, MD, YM or YD",
        "Date & Time|DAYS|DAYS(end_date, start_date)|Days between two dates",
        "Date & Time|NETWORKDAYS|NETWORKDAYS(start_date, end_date, [holidays])|Working days between two dates",
        "Date & Time|NETWORKDAYS.INTL|NETWORKDAYS.INTL(start_date, end_date, [weekend], [holidays])|Working days with custom weekends",
        "Date & Time|WORKDAY|WORKDAY(start_date, days, [holidays])|Date after a number of working days",
        "Date & Time|WORKDAY.INTL|WORKDAY.INTL(start_date, days, [weekend], [holidays])|Working-day date with custom weekends",
        "Date & Time|EOMONTH|EOMONTH(start_date, months)|Last day of a month",
        "Date & Time|EDATE|EDATE(start_date, months)|Same day some months later",
        "Date & Time|YEARFRAC|YEARFRAC(start_date, end_date, [basis])|Fraction of a year between two dates",
        "Array|FILTER|FILTER(array, include, [if_empty])|Rows or columns that meet a condition",
        "Array|SORT|SORT(array, [sort_index], [sort_order], [by_col])|Sorts an array",
        "Array|SORTBY|SORTBY(array, by_array1, [order1], ...)|Sorts by other arrays",
        "Array|UNIQUE|UNIQUE(array, [by_col], [exactly_once])|Distinct rows or columns",
        "Array|SEQUENCE|SEQUENCE(rows, [columns], [start], [step])|Series of numbers",
        "Array|RANDARRAY|RANDARRAY([rows], [columns], [min], [max], [whole_number])|Array of random numbers",
        "Array|TRANSPOSE|TRANSPOSE(array)|Swaps rows and columns",
        "Array|VSTACK|VSTACK(array1, [array2], ...)|Stacks arrays vertically",
        "Array|HSTACK|HSTACK(array1, [array2], ...)|Stacks arrays horizontally",
        "Array|TOCOL|TOCOL(array, [ignore], [scan_by_column])|Array to one column",
        "Array|TOROW|TOROW(array, [ignore], [scan_by_column])|Array to one row",
        "Array|TAKE|TAKE(array, rows, [columns])|First or last rows/columns",
        "Array|DROP|DROP(array, rows, [columns])|Removes rows/columns",
        "Array|CHOOSEROWS|CHOOSEROWS(array, row_num1, [row_num2], ...)|Picks rows",
        "Array|CHOOSECOLS|CHOOSECOLS(array, col_num1, [col_num2], ...)|Picks columns",
        "Advanced|LET|LET(name1, value1, [name2, value2], ..., calculation)|Names intermediate results inside a formula",
        "Advanced|LAMBDA|LAMBDA(parameter1, ..., calculation)|Creates a custom function",
        "Advanced|MAP|MAP(array1, [array2], ..., lambda)|Applies a LAMBDA to each element",
        "Advanced|REDUCE|REDUCE(initial_value, array, lambda)|Folds an array into one value",
        "Advanced|SCAN|SCAN(initial_value, array, lambda)|Running fold, returns every step",
        "Advanced|BYROW|BYROW(array, lambda)|Applies a LAMBDA to each row",
        "Advanced|BYCOL|BYCOL(array, lambda)|Applies a LAMBDA to each column",
        "Advanced|MAKEARRAY|MAKEARRAY(rows, columns, lambda)|Builds an array from a LAMBDA(row, col)",
        "Information|ISBLANK|ISBLANK(value)|TRUE if the cell is empty",
        "Information|ISNUMBER|ISNUMBER(value)|TRUE if the value is a number",
        "Information|ISTEXT|ISTEXT(value)|TRUE if the value is text",
        "Information|ISNONTEXT|ISNONTEXT(value)|TRUE if the value is not text",
        "Information|ISLOGICAL|ISLOGICAL(value)|TRUE if the value is TRUE or FALSE",
        "Information|ISERROR|ISERROR(value)|TRUE for any error",
        "Information|ISERR|ISERR(value)|TRUE for any error except #N/A",
        "Information|ISNA|ISNA(value)|TRUE for #N/A",
        "Information|ISREF|ISREF(value)|TRUE if the value is a reference",
        "Information|ISEVEN|ISEVEN(number)|TRUE if the number is even",
        "Information|ISODD|ISODD(number)|TRUE if the number is odd",
        "Information|ISFORMULA|ISFORMULA(reference)|TRUE if the cell contains a formula",
        "Information|FORMULATEXT|FORMULATEXT(reference)|Formula of a cell as text",
        "Information|TYPE|TYPE(value)|Type code of a value",
        "Information|N|N(value)|Value as a number",
        "Information|T|T(value)|Value as text",
        "Information|NA|NA()|The #N/A error",
        "Information|SHEET|SHEET([value])|Sheet number",
        "Information|SHEETS|SHEETS([reference])|Number of sheets",
    };

    private static final Map<String, Info> BY_NAME = new LinkedHashMap<>();

    static {
        for (String d : DATA) {
            String[] p = d.split("\\|", 4);
            BY_NAME.put(p[1], new Info(p[0], p[1], p[2], p[3]));
        }
    }

    public static List<Info> all() {
        return new ArrayList<>(BY_NAME.values());
    }

    public static Info get(String name) {
        return name == null ? null : BY_NAME.get(name.toUpperCase(Locale.ROOT));
    }

    public static List<Info> inCategory(String category) {
        List<Info> out = new ArrayList<>();
        for (Info i : BY_NAME.values()) if (i.category.equals(category)) out.add(i);
        return out;
    }

    /** Functions whose name starts with the prefix (case-insensitive), shortest names first. */
    public static List<Info> startingWith(String prefix, int limit) {
        String p = prefix.toUpperCase(Locale.ROOT);
        List<Info> out = new ArrayList<>();
        for (Info i : BY_NAME.values()) if (i.name.startsWith(p)) out.add(i);
        java.util.Collections.sort(out, (a, b) -> a.name.length() != b.name.length()
                ? a.name.length() - b.name.length() : a.name.compareTo(b.name));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    /** Search by name or description. */
    public static List<Info> search(String query) {
        String q = query.trim().toUpperCase(Locale.ROOT);
        List<Info> out = new ArrayList<>();
        if (q.isEmpty()) return all();
        for (Info i : BY_NAME.values()) if (i.name.startsWith(q)) out.add(i);
        for (Info i : BY_NAME.values()) {
            if (!out.contains(i) && (i.name.contains(q) || i.description.toUpperCase(Locale.ROOT).contains(q))) out.add(i);
        }
        return out;
    }

    /** Every registered function has a catalog entry and vice versa (used by tests). */
    public static List<String> mismatches() {
        List<String> bad = new ArrayList<>();
        for (String n : BY_NAME.keySet()) if (!FormulaFunctions.exists(n)) bad.add("catalog only: " + n);
        for (String n : FormulaFunctions.names()) if (!BY_NAME.containsKey(n)) bad.add("no catalog: " + n);
        return bad;
    }
}
