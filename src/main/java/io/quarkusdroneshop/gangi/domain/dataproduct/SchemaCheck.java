package io.quarkusdroneshop.gangi.domain.dataproduct;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * データの契約の検査。Avro のレコード定義と、JSON Schema の基本の指定
 * （type、required、properties、items、enum、additionalProperties: false）を確かめる。
 */
public final class SchemaCheck {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JsonNode schema;
    private final boolean avro;

    public SchemaCheck(String text) {
        try {
            schema = JSON.readTree(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("スキーマを JSON として読めません");
        }
        var type = schema.path("type").asString("");
        avro = (type.equals("record") || type.equals("enum")) && !schema.has("properties");
        if (!avro && !schema.has("type") && !schema.has("properties") && !schema.has("required")) {
            throw new IllegalArgumentException("Avro か JSON Schema のスキーマではありません");
        }
    }

    /** root は、応答の中でレコードがある場所（例 data.0）。問題がなければ空。 */
    public List<String> check(String body, String root) {
        JsonNode node;
        try {
            node = JSON.readTree(body);
        } catch (RuntimeException e) {
            return List.of("応答が JSON ではありません");
        }
        for (var part : root.isBlank() ? new String[0] : root.split("\\.")) {
            node = node == null ? null : node.isArray() && part.matches("\\d+") ? node.get(Integer.parseInt(part))
                    : node.get(part);
        }
        if (node == null) {
            return List.of("応答に " + root + " がありません");
        }
        var problems = new ArrayList<String>();
        if (avro) {
            avro(schema, node, "", problems);
        } else {
            json(schema, node, "", problems);
        }
        return problems;
    }

    private static String at(String path) {
        return path.isEmpty() ? "全体" : path;
    }

    private static void json(JsonNode s, JsonNode v, String path, List<String> out) {
        if (out.size() >= 5) {
            return;
        }
        var type = s.path("type");
        if (type.isString() && !jsonType(type.asString(""), v)) {
            out.add(at(path) + " の型が " + type.asString("") + " ではありません");
            return;
        }
        if (type.isArray() && type.valueStream().noneMatch(t -> jsonType(t.asString(""), v))) {
            out.add(at(path) + " の型が合いません");
            return;
        }
        if (s.has("enum") && s.path("enum").valueStream().noneMatch(v::equals)) {
            out.add(at(path) + " が決められた値ではありません");
        }
        if (v.isObject()) {
            s.path("required").forEach(r -> {
                if (!v.has(r.asString(""))) {
                    out.add(join(path, r.asString("")) + " がありません");
                }
            });
            var properties = s.path("properties");
            v.properties().forEach(e -> {
                var child = properties.get(e.getKey());
                if (child != null) {
                    json(child, e.getValue(), join(path, e.getKey()), out);
                } else if (s.path("additionalProperties").isBoolean() && !s.path("additionalProperties").asBoolean()) {
                    out.add(join(path, e.getKey()) + " は定義にありません");
                }
            });
        }
        if (v.isArray() && s.has("items")) {
            for (int i = 0; i < v.size(); i++) {
                json(s.get("items"), v.get(i), join(path, String.valueOf(i)), out);
            }
        }
    }

    private static boolean jsonType(String type, JsonNode v) {
        return switch (type) {
            case "object" -> v.isObject();
            case "array" -> v.isArray();
            case "string" -> v.isString();
            case "integer" -> v.isIntegralNumber();
            case "number" -> v.isNumber();
            case "boolean" -> v.isBoolean();
            case "null" -> v.isNull();
            default -> true;
        };
    }

    private static String join(String path, String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    private static void avro(JsonNode s, JsonNode v, String path, List<String> out) {
        if (out.size() >= 5) {
            return;
        }
        if (s.isArray()) {
            // union はどれか1つに合えばよい
            boolean any = s.valueStream().anyMatch(branch -> {
                var tried = new ArrayList<String>();
                avro(branch, v, path, tried);
                return tried.isEmpty();
            });
            if (!any) {
                out.add(at(path) + " の型が合いません");
            }
            return;
        }
        var type = s.isString() ? s.asString("") : s.path("type").asString("");
        boolean ok = switch (type) {
            case "null" -> v.isNull();
            case "boolean" -> v.isBoolean();
            case "int", "long" -> v.isIntegralNumber();
            case "float", "double" -> v.isNumber();
            case "string", "bytes", "fixed" -> v.isString();
            case "enum" -> v.isString() && s.path("symbols").valueStream().anyMatch(v::equals);
            case "record" -> v.isObject();
            case "array" -> v.isArray();
            case "map" -> v.isObject();
            // 別の場所で定義した型名は、ここでは確かめない
            default -> true;
        };
        if (!ok) {
            out.add(at(path) + " の型が " + type + " ではありません");
            return;
        }
        if (type.equals("record")) {
            s.path("fields").forEach(f -> {
                var name = f.path("name").asString("");
                if (v.has(name)) {
                    avro(f.get("type"), v.get(name), join(path, name), out);
                } else if (!f.has("default")) {
                    out.add(join(path, name) + " がありません");
                }
            });
        } else if (type.equals("array")) {
            for (int i = 0; i < v.size(); i++) {
                avro(s.get("items"), v.get(i), join(path, String.valueOf(i)), out);
            }
        } else if (type.equals("map")) {
            v.properties().forEach(e -> avro(s.get("values"), e.getValue(), join(path, e.getKey()), out));
        }
    }
}
