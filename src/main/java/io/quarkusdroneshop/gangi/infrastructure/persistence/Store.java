package io.quarkusdroneshop.gangi.infrastructure.persistence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tools.jackson.databind.ObjectMapper;

/** シナリオとレポートを JSON ファイルで残す。 */
@ApplicationScoped
public class Store {
    @ConfigProperty(name = "gangi.data-dir")
    String dir;

    @Inject
    ObjectMapper mapper;

    public <T> List<T> list(String kind, Class<T> type) {
        var folder = Path.of(dir, kind);
        var items = new ArrayList<T>();
        if (!Files.isDirectory(folder)) {
            return items;
        }
        try (var files = Files.list(folder)) {
            for (var file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                items.add(mapper.readValue(file.toFile(), type));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return items;
    }

    /**
     * 1件ずつ読んで、必要な形にしてから集める。大きなファイルを全件そろえて持たないため。
     * convert が null を返した分は入れない。順は list と同じ。
     */
    public <T, R> List<R> collect(String kind, Class<T> type, Function<T, R> convert) {
        var folder = Path.of(dir, kind);
        var items = new ArrayList<R>();
        if (!Files.isDirectory(folder)) {
            return items;
        }
        try (var files = Files.list(folder)) {
            for (var file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                var item = convert.apply(mapper.readValue(file.toFile(), type));
                if (item != null) {
                    items.add(item);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return items;
    }

    /**
     * 名前が「id.json」か「…-id.json」のファイルだけを読み、matches に合う最初の1件を返す。無ければ NotFoundException。
     */
    public <T> T find(String kind, String id, Class<T> type, Predicate<T> matches) {
        var folder = Path.of(dir, kind);
        if (!id.matches("[A-Za-z0-9\\-]{1,64}") || !Files.isDirectory(folder)) {
            throw new NotFoundException();
        }
        try (var files = Files.list(folder)) {
            return files.filter(f -> named(f.getFileName(), id)).sorted()
                    .map(f -> mapper.readValue(f.toFile(), type)).filter(matches).findFirst()
                    .orElseThrow(NotFoundException::new);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean named(Path file, String id) {
        var name = String.valueOf(file);
        return name.equals(id + ".json") || name.endsWith("-" + id + ".json");
    }

    public <T> T get(String kind, String id, Class<T> type) {
        var file = file(kind, id);
        if (!Files.exists(file)) {
            throw new NotFoundException();
        }
        return mapper.readValue(file.toFile(), type);
    }

    public synchronized void put(String kind, String id, Object value) {
        var file = file(kind, id);
        try {
            Files.createDirectories(file.getParent());
            var tmp = file.resolveSibling(id + ".tmp");
            // トークンも保存するので、持ち主だけが読める状態で作る
            Files.deleteIfExists(tmp);
            Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            mapper.writeValue(tmp.toFile(), value);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void delete(String kind, String id) {
        try {
            Files.deleteIfExists(file(kind, id));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** その種類の保存ファイルをすべて消す。 */
    public synchronized void clear(String kind) {
        var folder = Path.of(dir, kind);
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (var files = Files.list(folder)) {
            for (var file : files.toList()) {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path file(String kind, String id) {
        if (!id.matches("[A-Za-z0-9\\-]{1,64}")) {
            throw new NotFoundException();
        }
        return Path.of(dir, kind, id + ".json");
    }
}
