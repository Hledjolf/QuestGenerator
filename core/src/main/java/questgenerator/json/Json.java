package questgenerator.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON reader for quest sidecars.
 *
 * <p>Objects decode to {@link LinkedHashMap} (key order kept), arrays to {@link ArrayList}, numbers to
 * {@link Long} when written without a fraction or exponent and to {@link Double} otherwise, plus
 * {@link String}, {@link Boolean} and {@code null}. A duplicate key in one object is an error, since a sidecar
 * author who writes a key twice means one of them and we can't tell which.
 */
public final class Json {
    private Json() {}

    /** Thrown for text that isn't valid JSON; the message names the line and column. */
    public static final class ParseException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ParseException(String message) {
            super(message);
        }
    }

    public static Object parse(String text) {
        Reader r = new Reader(text);
        r.skipWs();
        Object v = r.value();
        r.skipWs();
        if (!r.atEnd()) throw r.error("unexpected text after the JSON value");
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) throw new ParseException("expected a JSON object at the top level, got " + typeName(v));
        return (Map<String, Object>) v;
    }

    /**
     * Writes a value as JSON: maps (string keys, in their own order), lists, strings, whole and fractional
     * numbers, booleans and null. Objects and lists inside the top level get a line each, so saves diff well.
     */
    public static String write(Object v) {
        StringBuilder b = new StringBuilder();
        write(b, v, 0);
        return b.toString();
    }

    /** As {@link #write(Object)}, on one line (an event's payload, a log). */
    public static String writeLine(Object v) {
        StringBuilder b = new StringBuilder();
        write(b, v, 2);
        return b.toString();
    }

    private static void write(StringBuilder b, Object v, int depth) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof String s) {
            quote(b, s);
        } else if (v instanceof Boolean || v instanceof Long || v instanceof Integer || v instanceof Short) {
            b.append(v);
        } else if (v instanceof Double d) {
            if (d.isNaN() || d.isInfinite()) throw new IllegalArgumentException("JSON has no " + d);
            b.append(d);
        } else if (v instanceof Map<?, ?> m) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String k)) throw new IllegalArgumentException("a JSON key must be text, not " + e.getKey());
                if (!first) b.append(',');
                first = false;
                if (depth < 2) newline(b, depth + 1);
                quote(b, k);
                b.append(':');
                write(b, e.getValue(), depth + 1);
            }
            if (!first && depth < 2) newline(b, depth);
            b.append('}');
        } else if (v instanceof Iterable<?> l) {
            b.append('[');
            boolean first = true;
            for (Object o : l) {
                if (!first) b.append(',');
                first = false;
                if (depth < 1) newline(b, depth + 1);
                write(b, o, depth + 1);
            }
            if (!first && depth < 1) newline(b, depth);
            b.append(']');
        } else {
            throw new IllegalArgumentException("can't write " + v.getClass().getSimpleName() + " as JSON");
        }
    }

    private static void newline(StringBuilder b, int depth) {
        b.append('\n');
        for (int k = 0; k < depth; k++) b.append("  ");
    }

    private static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        String hex = Integer.toHexString(c);
                        b.append("\\u");
                        for (int p = hex.length(); p < 4; p++) b.append('0');
                        b.append(hex);
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        b.append('"');
    }

    /** A 64-bit FNV-1a hash of the text's characters, as 16 hex digits: a quick "has this changed". Not for secrets. */
    public static String hash(String text) {
        long h = 0xcbf29ce484222325L;
        for (int k = 0; k < text.length(); k++) {
            char c = text.charAt(k);
            h = (h ^ (c & 0xff)) * 0x100000001b3L;
            h = (h ^ (c >>> 8)) * 0x100000001b3L;
        }
        String hex = Long.toHexString(h);
        StringBuilder b = new StringBuilder();
        for (int p = hex.length(); p < 16; p++) b.append('0');
        return b.append(hex).toString();
    }

    /** The JSON type of a decoded value, for messages: object, array, string, number, true/false or null. */
    public static String typeName(Object v) {
        if (v == null) return "null";
        if (v instanceof Map) return "an object";
        if (v instanceof List) return "a list";
        if (v instanceof String) return "text";
        if (v instanceof Boolean) return "true/false";
        if (v instanceof Number) return "a number";
        return v.getClass().getSimpleName();
    }

    private static final class Reader {
        private final String s;
        private int i;

        Reader(String text) {
            this.s = text.startsWith("﻿") ? text.substring(1) : text;
        }

        boolean atEnd() {
            return i >= s.length();
        }

        ParseException error(String msg) {
            int line = 1;
            int col = 1;
            for (int k = 0; k < Math.min(i, s.length()); k++) {
                if (s.charAt(k) == '\n') {
                    line++;
                    col = 1;
                } else {
                    col++;
                }
            }
            return new ParseException(msg + " (line " + line + ", column " + col + ")");
        }

        void skipWs() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
                else break;
            }
        }

        Object value() {
            if (atEnd()) throw error("unexpected end of text");
            char c = s.charAt(i);
            switch (c) {
                case '{':
                    return object();
                case '[':
                    return array();
                case '"':
                    return string();
                case 't':
                    return literal("true", Boolean.TRUE);
                case 'f':
                    return literal("false", Boolean.FALSE);
                case 'n':
                    return literal("null", null);
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw error("unexpected character '" + c + "'");
            }
        }

        Object literal(String word, Object v) {
            if (!s.startsWith(word, i)) throw error("expected " + word);
            i += word.length();
            return v;
        }

        Map<String, Object> object() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            skipWs();
            if (!atEnd() && s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                skipWs();
                if (atEnd() || s.charAt(i) != '"') throw error("expected a key in quotes");
                int keyAt = i;
                String k = string();
                if (m.containsKey(k)) {
                    i = keyAt;
                    throw error("the key \"" + k + "\" appears twice in one object");
                }
                skipWs();
                if (atEnd() || s.charAt(i) != ':') throw error("expected ':' after key \"" + k + "\"");
                i++;
                skipWs();
                m.put(k, value());
                skipWs();
                if (atEnd()) throw error("unterminated object");
                char c = s.charAt(i++);
                if (c == '}') return m;
                if (c != ',') {
                    i--;
                    throw error("expected ',' or '}'");
                }
            }
        }

        List<Object> array() {
            List<Object> a = new ArrayList<>();
            i++;
            skipWs();
            if (!atEnd() && s.charAt(i) == ']') {
                i++;
                return a;
            }
            while (true) {
                skipWs();
                a.add(value());
                skipWs();
                if (atEnd()) throw error("unterminated list");
                char c = s.charAt(i++);
                if (c == ']') return a;
                if (c != ',') {
                    i--;
                    throw error("expected ',' or ']'");
                }
            }
        }

        String string() {
            StringBuilder b = new StringBuilder();
            i++;
            while (true) {
                if (atEnd()) throw error("unterminated string");
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c == '\\') {
                    if (atEnd()) throw error("unterminated escape");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"': b.append('"'); break;
                        case '\\': b.append('\\'); break;
                        case '/': b.append('/'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'u':
                            if (i + 4 > s.length()) throw error("bad \\u escape");
                            int code = 0;
                            for (int k = 0; k < 4; k++) {
                                int d = Character.digit(s.charAt(i + k), 16);
                                if (d < 0) throw error("bad \\u escape");
                                code = code * 16 + d;
                            }
                            b.append((char) code);
                            i += 4;
                            break;
                        default:
                            throw error("bad escape \\" + e);
                    }
                } else if (c < 0x20) {
                    i--;
                    throw error("control character in string");
                } else {
                    b.append(c);
                }
            }
        }

        Object number() {
            int start = i;
            if (s.charAt(i) == '-') i++;
            int intStart = i;
            while (i < s.length() && isDigit(s.charAt(i))) i++;
            if (i == intStart) throw error("bad number");
            if (s.charAt(intStart) == '0' && i - intStart > 1) {
                i = start;
                throw error("numbers can't start with 0");
            }
            boolean fraction = false;
            if (i < s.length() && s.charAt(i) == '.') {
                fraction = true;
                i++;
                int d = i;
                while (i < s.length() && isDigit(s.charAt(i))) i++;
                if (i == d) throw error("bad number: digits must follow '.'");
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                fraction = true;
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                int d = i;
                while (i < s.length() && isDigit(s.charAt(i))) i++;
                if (i == d) throw error("bad number: digits must follow the exponent");
            }
            String t = s.substring(start, i);
            if (!fraction) {
                try {
                    return Long.parseLong(t);
                } catch (NumberFormatException tooBig) {
                    i = start;
                    throw error("number too large: " + t);
                }
            }
            return Double.parseDouble(t);
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }
    }
}
