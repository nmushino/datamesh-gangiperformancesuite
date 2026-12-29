package io.quarkusdroneshop.gangi.domain.dataproduct;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** 外部の定義ファイルから取り込むデータプロダクト。skipped は対象外だった件数。 */
public record ProductImport(List<Product> products, int skipped) {

    /** すべて確かめて返す。保存はしない。 */
    public static ProductImport parse(JsonNode file) {
        var products = new ArrayList<Product>();
        int skipped = 0;
        for (var p : file.path("products")) {
            if (!p.path("source").path("type").asString("").equals("trino")) {
                skipped++;
                continue;
            }
            var name = p.path("name").asString("");
            var product = new Product(
                    UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(), name,
                    p.path("source").path("table").asString(""), p.path("timeColumn").asString(""),
                    strings(p.path("keyColumns")), strings(p.path("columns")),
                    p.path("loadEffect").asString("increase"), p.path("orderIdColumn").asString(""),
                    p.path("maxDelaySeconds").asInt(120), p.path("site").asString(""));
            checkProduct(product);
            products.add(product);
        }
        if (products.isEmpty()) {
            throw new IllegalArgumentException("Trino の表を指定したデータプロダクトがありません");
        }
        return new ProductImport(products, skipped);
    }

    private static List<String> strings(JsonNode array) {
        var out = new ArrayList<String>();
        array.forEach(n -> out.add(n.asString("")));
        return out;
    }

    /** 表と列の名前は SQL に入れるので、使える文字を限る。 */
    private static void checkProduct(Product p) {
        var column = "[a-z_][a-z0-9_]*";
        var columns = new ArrayList<>(p.columns());
        columns.addAll(p.keyColumns());
        java.util.stream.Stream.of(p.timeColumn(), p.orderIdColumn()).filter(c -> !c.isEmpty())
                .forEach(columns::add);
        if (!p.name().matches("[A-Za-z0-9._-]{1,80}") || !p.table().matches(column + "(\\." + column + "){0,2}")
                || columns.stream().anyMatch(c -> !c.matches(column))
                || !List.of("increase", "sometimes", "none").contains(p.loadEffect()) || p.maxDelaySeconds() < 1) {
            throw new IllegalArgumentException("データプロダクトの定義が正しくありません: " + p.name());
        }
    }
}
