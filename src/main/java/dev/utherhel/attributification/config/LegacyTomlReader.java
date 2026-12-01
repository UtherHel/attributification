package dev.utherhel.attributification.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reads the TOML that Fzzy Config wrote for Attributification 2.0.x into a Gson tree, so
 * {@link LegacyMappingConverter} treats it like the JSON5 file. No dependency: this covers the part of TOML a config
 * file uses, and some more so a hand-edited file still reads:
 * <ul>
 *   <li>{@code # comments}, blank lines, LF and CRLF line ends, a BOM</li>
 *   <li>{@code [table]} and {@code [[array of tables]]} headers, with dotted and quoted names</li>
 *   <li>{@code key = value} with bare, quoted and dotted keys</li>
 *   <li>strings in double quotes (with escapes) and single quotes, also the multi-line {@code """} / {@code '''}</li>
 *   <li>integers (also hex, octal, binary, with {@code _}), floats (also exponents, {@code inf}, {@code nan}),
 *   booleans, arrays (over several lines, with a trailing comma), inline tables</li>
 *   <li>dates and times are kept as their text</li>
 * </ul>
 * A key given twice keeps its last value (TOML calls that an error; here it is not worth losing the file over).
 * Anything else throws an {@link IllegalArgumentException} that names the line.
 */
final class LegacyTomlReader {

    private static final Pattern INTEGER = Pattern.compile("[+-]?\\d+");
    private static final Pattern FLOAT = Pattern.compile("[+-]?\\d+(\\.\\d+)?([eE][+-]?\\d+)?");
    private static final Pattern DATE_OR_TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}.*|\\d{2}:\\d{2}.*");

    private final String text;
    private final JsonObject root = new JsonObject();
    private int pos;

    private LegacyTomlReader(String text) {
        this.text = text;
    }

    /** The document as a JSON object: tables become objects, arrays of tables arrays of objects. */
    static JsonObject parse(String content) {
        if (content.startsWith("\uFEFF")) content = content.substring(1);
        return new LegacyTomlReader(content).document();
    }

    private JsonObject document() {
        JsonObject current = root;
        while (true) {
            skipBlank();
            if (eof()) return root;
            if (peek() == '[') {
                boolean arrayOfTables = peekAt(1) == '[';
                pos += arrayOfTables ? 2 : 1;
                List<String> path = keyPath();
                expect(']');
                if (arrayOfTables) expect(']');
                current = arrayOfTables ? appendTable(path) : openTable(path);
            } else {
                List<String> path = keyPath();
                expect('=');
                skipSpaces();
                put(current, path, value());
            }
            endOfLine();
        }
    }

    // ── Tables ──────────────────────────────────────────────────────────

    /** The table {@code key} of {@code table}, created if missing; for an array of tables, its last table. */
    private JsonObject child(JsonObject table, String key) {
        JsonElement e = table.get(key);
        if (e == null || e.isJsonNull()) {
            JsonObject created = new JsonObject();
            table.add(key, created);
            return created;
        }
        if (e.isJsonObject()) return e.getAsJsonObject();
        if (e.isJsonArray()) {
            JsonArray array = e.getAsJsonArray();
            if (array.size() > 0 && array.get(array.size() - 1).isJsonObject()) {
                return array.get(array.size() - 1).getAsJsonObject();
            }
        }
        throw error("'" + key + "' is already a value, not a table");
    }

    private JsonObject openTable(List<String> path) {
        JsonObject table = root;
        for (String key : path) table = child(table, key);
        return table;
    }

    private JsonObject appendTable(List<String> path) {
        JsonObject table = root;
        for (int i = 0; i < path.size() - 1; i++) table = child(table, path.get(i));
        String last = path.get(path.size() - 1);
        JsonElement e = table.get(last);
        JsonArray array;
        if (e == null || e.isJsonNull()) {
            array = new JsonArray();
            table.add(last, array);
        } else if (e.isJsonArray()) {
            array = e.getAsJsonArray(); // also "name = [ ]" followed by [[name]] tables
        } else {
            throw error("'" + last + "' is already a value or a table, not an array of tables");
        }
        JsonObject entry = new JsonObject();
        array.add(entry);
        return entry;
    }

    private void put(JsonObject table, List<String> path, JsonElement value) {
        for (int i = 0; i < path.size() - 1; i++) table = child(table, path.get(i));
        table.add(path.get(path.size() - 1), value);
    }

    // ── Keys ────────────────────────────────────────────────────────────

    /** {@code a.b."c d"}, with spaces around the parts and after the last one skipped. */
    private List<String> keyPath() {
        List<String> keys = new ArrayList<>();
        while (true) {
            skipSpaces();
            keys.add(key());
            skipSpaces();
            if (eof() || peek() != '.') return keys;
            pos++;
        }
    }

    private String key() {
        if (eof()) throw error("expected a key");
        char c = peek();
        if (c == '"') return basicString();
        if (c == '\'') return literalString();
        int start = pos;
        while (!eof() && isBare(peek())) pos++;
        if (pos == start) throw error("expected a key, found '" + c + "'");
        return text.substring(start, pos);
    }

    private static boolean isBare(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
    }

    // ── Values ──────────────────────────────────────────────────────────

    private JsonElement value() {
        if (eof()) throw error("expected a value");
        char c = peek();
        if (c == '"') return new JsonPrimitive(text.startsWith("\"\"\"", pos) ? multiLineBasicString() : basicString());
        if (c == '\'') return new JsonPrimitive(text.startsWith("'''", pos) ? multiLineLiteralString() : literalString());
        if (c == '[') return array();
        if (c == '{') return inlineTable();
        if (word("true")) return new JsonPrimitive(true);
        if (word("false")) return new JsonPrimitive(false);
        return scalar();
    }

    /** Consumes {@code w} if it stands here as a whole word. */
    private boolean word(String w) {
        if (!text.startsWith(w, pos)) return false;
        int end = pos + w.length();
        if (end < text.length() && isBare(text.charAt(end))) return false;
        pos = end;
        return true;
    }

    /** A number, or a date or a time kept as text. */
    private JsonElement scalar() {
        int start = pos;
        while (!eof() && " \t\r\n,]}#".indexOf(peek()) < 0) pos++;
        String token = text.substring(start, pos);
        if (token.isEmpty()) throw error("expected a value, found '" + peek() + "'");
        String t = token.replace("_", "");
        String lower = t.toLowerCase(Locale.ROOT);
        try {
            if (lower.equals("inf") || lower.equals("+inf")) return new JsonPrimitive(Double.POSITIVE_INFINITY);
            if (lower.equals("-inf")) return new JsonPrimitive(Double.NEGATIVE_INFINITY);
            if (lower.equals("nan") || lower.equals("+nan") || lower.equals("-nan")) return new JsonPrimitive(Double.NaN);
            if (lower.startsWith("0x")) return new JsonPrimitive(Long.parseLong(t.substring(2), 16));
            if (lower.startsWith("0o")) return new JsonPrimitive(Long.parseLong(t.substring(2), 8));
            if (lower.startsWith("0b")) return new JsonPrimitive(Long.parseLong(t.substring(2), 2));
            if (INTEGER.matcher(t).matches()) {
                try {
                    return new JsonPrimitive(Long.parseLong(t.startsWith("+") ? t.substring(1) : t));
                } catch (NumberFormatException tooLong) {
                    return new JsonPrimitive(Double.parseDouble(t));
                }
            }
            if (FLOAT.matcher(t).matches()) return new JsonPrimitive(Double.parseDouble(t));
        } catch (NumberFormatException e) {
            throw error("'" + token + "' is not a number");
        }
        if (DATE_OR_TIME.matcher(token).matches()) return new JsonPrimitive(token);
        throw error("unknown value '" + token + "' (a string needs quotes)");
    }

    private JsonArray array() {
        pos++; // [
        JsonArray array = new JsonArray();
        while (true) {
            skipBlank();
            if (eof()) throw error("the array is not closed with ]");
            if (peek() == ']') {
                pos++;
                return array;
            }
            array.add(value());
            skipBlank();
            if (eof()) throw error("the array is not closed with ]");
            if (peek() == ',') {
                pos++;
            } else if (peek() != ']') {
                throw error("expected , or ] in the array, found '" + peek() + "'");
            }
        }
    }

    /** {@code { a = 1, b = "x" }}; newlines inside are accepted too. */
    private JsonObject inlineTable() {
        pos++; // {
        JsonObject table = new JsonObject();
        while (true) {
            skipBlank();
            if (eof()) throw error("the inline table is not closed with }");
            if (peek() == '}') {
                pos++;
                return table;
            }
            List<String> path = keyPath();
            expect('=');
            skipSpaces();
            put(table, path, value());
            skipBlank();
            if (eof()) throw error("the inline table is not closed with }");
            if (peek() == ',') {
                pos++;
            } else if (peek() != '}') {
                throw error("expected , or } in the inline table, found '" + peek() + "'");
            }
        }
    }

    // ── Strings ─────────────────────────────────────────────────────────

    private String basicString() {
        pos++; // "
        StringBuilder out = new StringBuilder();
        while (true) {
            if (eof() || peek() == '\n' || peek() == '\r') throw error("the string is not closed with \"");
            char c = peek();
            if (c == '"') {
                pos++;
                return out.toString();
            }
            if (c == '\\') {
                escape(out, false);
            } else {
                out.append(c);
                pos++;
            }
        }
    }

    private String multiLineBasicString() {
        pos += 3;
        skipFirstNewline();
        StringBuilder out = new StringBuilder();
        while (true) {
            if (eof()) throw error("the string is not closed with \"\"\"");
            if (text.startsWith("\"\"\"", pos)) {
                closeMultiLine(out, '"');
                return out.toString();
            }
            if (peek() == '\\') {
                escape(out, true);
            } else {
                out.append(peek());
                pos++;
            }
        }
    }

    private String literalString() {
        pos++; // '
        int start = pos;
        while (true) {
            if (eof() || peek() == '\n' || peek() == '\r') throw error("the string is not closed with '");
            if (peek() == '\'') {
                String s = text.substring(start, pos);
                pos++;
                return s;
            }
            pos++;
        }
    }

    private String multiLineLiteralString() {
        pos += 3;
        skipFirstNewline();
        StringBuilder out = new StringBuilder();
        while (true) {
            if (eof()) throw error("the string is not closed with '''");
            if (text.startsWith("'''", pos)) {
                closeMultiLine(out, '\'');
                return out.toString();
            }
            out.append(peek());
            pos++;
        }
    }

    /** At three or more quotes: up to two of them belong to the string, the last three close it. */
    private void closeMultiLine(StringBuilder out, char quote) {
        int n = 0;
        while (pos + n < text.length() && text.charAt(pos + n) == quote && n < 5) n++;
        for (int i = 3; i < n; i++) out.append(quote);
        pos += n;
    }

    private void skipFirstNewline() {
        if (text.startsWith("\r\n", pos)) {
            pos += 2;
        } else if (text.startsWith("\n", pos)) {
            pos++;
        }
    }

    private void escape(StringBuilder out, boolean multiLine) {
        pos++; // backslash
        if (eof()) throw error("a string ends in \\");
        char e = text.charAt(pos++);
        switch (e) {
            case 'b': out.append('\b'); break;
            case 't': out.append('\t'); break;
            case 'n': out.append('\n'); break;
            case 'f': out.append('\f'); break;
            case 'r': out.append('\r'); break;
            case 'e': out.append('\u001B'); break;
            case '"': out.append('"'); break;
            case '\\': out.append('\\'); break;
            case 'u': out.appendCodePoint(hex(4)); break;
            case 'U': out.appendCodePoint(hex(8)); break;
            default:
                if (multiLine && (e == ' ' || e == '\t' || e == '\r' || e == '\n')) {
                    // a line-ending backslash: the newline and the whitespace after it are dropped
                    while (!eof() && " \t\r\n".indexOf(peek()) >= 0) pos++;
                    break;
                }
                throw error("unknown escape \\" + e + " in a string");
        }
    }

    private int hex(int digits) {
        if (pos + digits > text.length()) throw error("\\u or \\U needs " + digits + " hex digits");
        try {
            int cp = Integer.parseInt(text.substring(pos, pos + digits), 16);
            if (!Character.isValidCodePoint(cp)) throw error("\\u" + text.substring(pos, pos + digits) + " is not a character");
            pos += digits;
            return cp;
        } catch (NumberFormatException ex) {
            throw error("\\u or \\U needs " + digits + " hex digits");
        }
    }

    // ── Whitespace ──────────────────────────────────────────────────────

    /** Spaces, tabs, newlines and comments. */
    private void skipBlank() {
        while (!eof()) {
            char c = peek();
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                pos++;
            } else if (c == '#') {
                skipComment();
            } else {
                return;
            }
        }
    }

    private void skipSpaces() {
        while (!eof() && (peek() == ' ' || peek() == '\t')) pos++;
    }

    private void skipComment() {
        while (!eof() && peek() != '\n') pos++;
    }

    /** After a key/value pair or a header only spaces and a comment may follow on the line. */
    private void endOfLine() {
        skipSpaces();
        if (!eof() && peek() == '#') skipComment();
        if (eof()) return;
        if (peek() == '\r' && peekAt(1) == '\n') {
            pos += 2;
        } else if (peek() == '\n') {
            pos++;
        } else {
            throw error("expected the end of the line, found '" + peek() + "'");
        }
    }

    // ── Cursor ──────────────────────────────────────────────────────────

    private boolean eof() {
        return pos >= text.length();
    }

    private char peek() {
        return text.charAt(pos);
    }

    private char peekAt(int offset) {
        return pos + offset < text.length() ? text.charAt(pos + offset) : '\0';
    }

    private void expect(char c) {
        skipSpaces();
        if (eof() || peek() != c) throw error("expected '" + c + "'" + (eof() ? " at the end of the file" : ", found '" + peek() + "'"));
        pos++;
    }

    private IllegalArgumentException error(String message) {
        int line = 1;
        for (int i = 0; i < Math.min(pos, text.length()); i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return new IllegalArgumentException("TOML line " + line + ": " + message);
    }
}
