package io.quarkusdroneshop.gangi.domain.scenario;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ${name} の差し込み。 */
public final class Templates {
    private static final Pattern VAR = Pattern.compile("\\$\\{([A-Za-z0-9_.\\-]+)}");

    private Templates() {
    }

    public static String apply(String text, Map<String, String> vars) {
        if (text == null || text.indexOf('$') < 0) {
            return text;
        }
        var m = VAR.matcher(text);
        var out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(resolve(m.group(1), vars)));
        }
        return m.appendTail(out).toString();
    }

    public static String secret(String name) {
        return System.getenv("GANGI_SECRET_" + name.substring(7).toUpperCase().replaceAll("[^A-Z0-9]", "_"));
    }

    private static String resolve(String name, Map<String, String> vars) {
        if (name.equals("uuid")) {
            return UUID.randomUUID().toString();
        }
        String value;
        if (name.startsWith("secret.")) {
            // 対象へ任意の環境変数が漏れないよう、GANGI_SECRET_ で始まるものだけ読む
            value = secret(name);
        } else {
            value = vars.get(name);
        }
        if (value == null) {
            throw new IllegalStateException("値がありません: ${" + name + "}");
        }
        return value;
    }
}
