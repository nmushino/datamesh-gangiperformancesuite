package io.quarkusdroneshop.gangi.domain.scenario;

/** type: regex（1番目のグループ） / json（a.0.b 形式） / header */
public record Extract(String name, String type, String expr) {
}
