package com.mine.vent.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析/序列化（零外部依赖，JDK 自带）。
 * 支持 Map/List/String/Double/Boolean/null，数值统一按 double 接收，
 * 业务层按需取 int。仅用于本服务的配置报文，不追求成为通用库。
 */
public final class Json {

    private Json() {}

    // ---------------- 解析 ----------------

    public static Object parse(String s) {
        Parser p = new Parser(s);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        if (p.pos < s.length()) throw new IllegalArgumentException("JSON 尾部有多余字符 @" + p.pos);
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String s) {
        Object o = parse(s);
        if (!(o instanceof Map)) throw new IllegalArgumentException("期望 JSON 对象");
        return (Map<String, Object>) o;
    }

    /**
     * 兼容两种集合形态：JSON 数组直接返回；JSON 对象（Map&lt;id, 子对象&gt;）
     * 展开为列表，并把 key 作为子对象的 id/faceId 字段（若子对象未显式提供）。
     */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> normalizeList(Map<String, Object> parent, String key, String idField) {
        Object raw = parent.get(key);
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) if (o instanceof Map) out.add((Map<String, Object>) o);
        } else if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                Map<String, Object> item = new LinkedHashMap<>((Map<String, Object>) e.getValue());
                item.putIfAbsent(idField, String.valueOf(e.getKey()));
                out.add(item);
            }
        }
        return out;
    }

    private static final class Parser {
        final String s;
        int pos;

        Parser(String s) { this.s = s; }

        void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        Object value() {
            skipWs();
            if (pos >= s.length()) throw err("意外结束");
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't', 'f' -> bool();
                case 'n' -> nul();
                default -> number();
            };
        }

        Map<String, Object> object() {
            Map<String, Object> m = new LinkedHashMap<>();
            expect('{');
            skipWs();
            if (peek() == '}') { pos++; return m; }
            while (true) {
                skipWs();
                String k = string();
                skipWs();
                expect(':');
                Object v = value();
                m.put(k, v);
                skipWs();
                char c = next();
                if (c == ',') continue;
                if (c == '}') break;
                throw err("对象中应为 , 或 }");
            }
            return m;
        }

        List<Object> array() {
            List<Object> l = new ArrayList<>();
            expect('[');
            skipWs();
            if (peek() == ']') { pos++; return l; }
            while (true) {
                l.add(value());
                skipWs();
                char c = next();
                if (c == ',') continue;
                if (c == ']') break;
                throw err("数组中应为 , 或 ]");
            }
            return l;
        }

        String string() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') break;
                if (c == '\\') {
                    char e = next();
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            int hex = Integer.parseInt(s.substring(pos, pos + 4), 16);
                            pos += 4;
                            sb.append((char) hex);
                        }
                        default -> throw err("非法转义 \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        Object number() {
            int start = pos;
            if (peek() == '-') pos++;
            while (pos < s.length() && "0123456789+-.eE".indexOf(s.charAt(pos)) >= 0) pos++;
            String tok = s.substring(start, pos);
            if (tok.isEmpty() || tok.equals("-")) throw err("非法数字");
            return Double.parseDouble(tok);
        }

        Boolean bool() {
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            throw err("非法字面量");
        }

        Object nul() {
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            throw err("非法字面量");
        }

        char peek() { return pos >= s.length() ? '\0' : s.charAt(pos); }
        char next() { if (pos >= s.length()) throw err("意外结束"); return s.charAt(pos++); }
        void expect(char c) {
            if (peek() != c) throw err("期望 '" + c + "'");
            pos++;
        }
        IllegalArgumentException err(String m) {
            return new IllegalArgumentException(m + " @" + pos);
        }
    }

    // ---------------- 序列化 ----------------

    public static String write(Object o) {
        StringBuilder sb = new StringBuilder();
        write(sb, o, 0, false);
        return sb.toString();
    }

    public static String writePretty(Object o) {
        StringBuilder sb = new StringBuilder();
        write(sb, o, 0, true);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object o, int indent, boolean pretty) {
        if (o == null) { sb.append("null"); return; }
        if (o instanceof String s) { writeString(sb, s); return; }
        if (o instanceof Boolean b) { sb.append(b.booleanValue()); return; }
        if (o instanceof Number n) { writeNumber(sb, n.doubleValue()); return; }
        if (o instanceof Map<?, ?> map) {
            if (map.isEmpty()) { sb.append("{}"); return; }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                if (pretty) sb.append('\n').append(" ".repeat(indent + 2));
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(pretty ? ": " : ":");
                write(sb, e.getValue(), indent + 2, pretty);
            }
            if (pretty) sb.append('\n').append(" ".repeat(indent));
            sb.append('}');
        } else if (o instanceof List<?> list) {
            if (list.isEmpty()) { sb.append("[]"); return; }
            sb.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) sb.append(',');
                first = false;
                if (pretty) sb.append('\n').append(" ".repeat(indent + 2));
                write(sb, item, indent + 2, pretty);
            }
            if (pretty) sb.append('\n').append(" ".repeat(indent));
            sb.append(']');
        } else if (o.getClass().isArray()) {
            writeArray(sb, o, indent, pretty);
        } else if (isPojo(o)) {
            writePojo(sb, o, indent, pretty);
        } else {
            writeString(sb, String.valueOf(o));
        }
    }

    private static boolean isPojo(Object o) {
        Package p = o.getClass().getPackage();
        return p != null && p.getName().startsWith("com.mine.vent");
    }

    /** 反射序列化本项目 POJO 的 public 字段（含继承），按字段名排序保证稳定。 */
    private static void writePojo(StringBuilder sb, Object o, int indent, boolean pretty) {
        java.util.List<java.lang.reflect.Field> fields = new java.util.ArrayList<>();
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                fields.add(f);
            }
            c = c.getSuperclass();
        }
        fields.sort(java.util.Comparator.comparing(java.lang.reflect.Field::getName));
        if (fields.isEmpty()) { sb.append("{}"); return; }
        sb.append('{');
        boolean first = true;
        for (java.lang.reflect.Field f : fields) {
            Object v;
            try {
                f.setAccessible(true);
                v = f.get(o);
            } catch (IllegalAccessException e) {
                continue;
            }
            if (!first) sb.append(',');
            first = false;
            if (pretty) sb.append('\n').append(" ".repeat(indent + 2));
            writeString(sb, f.getName());
            sb.append(pretty ? ": " : ":");
            write(sb, v, indent + 2, pretty);
        }
        if (pretty) sb.append('\n').append(" ".repeat(indent));
        sb.append('}');
    }

    private static void writeArray(StringBuilder sb, Object o, int indent, boolean pretty) {
        int n = java.lang.reflect.Array.getLength(o);
        if (n == 0) { sb.append("[]"); return; }
        sb.append('[');
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            if (pretty) sb.append('\n').append(" ".repeat(indent + 2));
            write(sb, java.lang.reflect.Array.get(o, i), indent + 2, pretty);
        }
        if (pretty) sb.append('\n').append(" ".repeat(indent));
        sb.append(']');
    }

    private static void writeNumber(StringBuilder sb, double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) { sb.append("null"); return; }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) sb.append(Long.toString((long) d));
        else sb.append(Double.toString(d));
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    // ---------------- 取值辅助 ----------------

    public static Map<String, Object> obj(Map<String, Object> m, String k) {
        Object o = m.get(k);
        return o instanceof Map ? cast(o) : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static <T> T cast(Object o) { return (T) o; }

    public static List<Map<String, Object>> objList(Map<String, Object> m, String k) {
        List<Map<String, Object>> out = new ArrayList<>();
        Object o = m.get(k);
        if (o instanceof List<?> l) {
            for (Object x : l) if (x instanceof Map) out.add(cast(x));
        }
        return out;
    }

    public static String str(Map<String, Object> m, String k, String def) {
        Object o = m.get(k);
        return o == null ? def : String.valueOf(o);
    }

    public static double dbl(Map<String, Object> m, String k, double def) {
        Object o = m.get(k);
        return o instanceof Number n ? n.doubleValue() : def;
    }

    public static int integer(Map<String, Object> m, String k, int def) {
        Object o = m.get(k);
        return o instanceof Number n ? n.intValue() : def;
    }

    public static boolean bool(Map<String, Object> m, String k, boolean def) {
        Object o = m.get(k);
        return o instanceof Boolean b ? b : def;
    }
}
