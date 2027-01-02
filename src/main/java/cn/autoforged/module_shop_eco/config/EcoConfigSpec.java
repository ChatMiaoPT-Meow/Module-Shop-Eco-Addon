package cn.autoforged.module_shop_eco.config;


import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.apache.commons.lang3.tuple.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 轻量 TOML 配置规格实现（替代 NeoForge {@code ModConfigSpec}）。
 *
 * <p>保持与原版完全相同的 Builder API 与 {@code config/module_shop_eco-common.toml} 文件格式、分节与注释。</p>
 */
public final class EcoConfigSpec {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_eco/config");
    private static final String FILE_NAME = "module_shop_eco-common.toml";

    private final List<Entry<?>> entries;
    private final Map<String, Entry<?>> byPath = new LinkedHashMap<>();
    private final Path file;
    private final List<Runnable> changeListeners = new CopyOnWriteArrayList<>();

    private EcoConfigSpec(List<Entry<?>> entries) {
        this.entries = entries;
        this.file = EcoPlatform.configDir().resolve(FILE_NAME);
        for (Entry<?> entry : entries) {
            entry.owner = this;
            this.byPath.put(entry.fullPath, entry);
        }
        load();
    }

    public void onChange(Runnable listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }

    public Path file() {
        return file;
    }

    public synchronized void save() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            StringBuilder out = new StringBuilder();
            out.append("# Module-Shop: Eco configuration (Fabric 26.3).\n");
            String currentSection = null;
            for (Entry<?> entry : entries) {
                if (entry.section == null ? currentSection != null : !entry.section.equals(currentSection)) {
                    if (out.length() > 0) {
                        out.append('\n');
                    }
                    currentSection = entry.section;
                    if (currentSection != null && !currentSection.isEmpty()) {
                        out.append('[').append(currentSection).append("]\n");
                    }
                }
                for (String line : entry.comment) {
                    for (String part : line.split("\\R")) {
                        out.append("# ").append(part).append('\n');
                    }
                }
                out.append(entry.name).append(" = ").append(entry.formatted()).append('\n');
            }
            Files.writeString(file, out.toString(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            LOG.warn("模块商店配置写入失败：{}", error.toString(), error);
        }
        notifyChanged();
    }

    private void notifyChanged() {
        for (Runnable listener : changeListeners) {
            try {
                listener.run();
            } catch (Throwable error) {
                LOG.warn("模块商店配置变更监听器执行失败：{}", error.toString());
            }
        }
    }

    private synchronized void load() {
        try {
            if (!Files.isRegularFile(file)) {
                if (EcoPlatform.isLoaderAvailable()) {
                    save();
                }
                return;
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            String section = null;
            for (int index = 0; index < lines.size(); index++) {
                String line = stripComment(lines.get(index)).trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.startsWith("[") && line.endsWith("]")) {
                    section = line.substring(1, line.length() - 1).trim();
                    continue;
                }
                int equals = line.indexOf('=');
                if (equals <= 0) {
                    continue;
                }
                String key = line.substring(0, equals).trim();
                String raw = line.substring(equals + 1).trim();
                if (raw.startsWith("[")) {
                    while (!balanced(raw) && index + 1 < lines.size()) {
                        index++;
                        raw = raw + " " + stripComment(lines.get(index)).trim();
                    }
                }
                String fullPath = section == null || section.isEmpty() ? key : section + "." + key;
                Entry<?> entry = byPath.get(fullPath);
                if (entry != null) {
                    entry.read(raw);
                }
            }
        } catch (Throwable error) {
            LOG.warn("模块商店配置读取失败，将使用默认值：{}", error.toString());
        }
    }

    private static boolean balanced(String raw) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            }
        }
        return depth <= 0;
    }

    private static String stripComment(String line) {
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static Object parse(String raw) {
        String value = raw.trim();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
            return unescape(value.substring(1, value.length() - 1));
        }
        if (value.startsWith("'") && value.endsWith("'") && value.length() >= 2) {
            return value.substring(1, value.length() - 1);
        }
        if (value.startsWith("[") && value.endsWith("]")) {
            List<String> list = new ArrayList<>();
            String body = value.substring(1, value.length() - 1).trim();
            if (body.isEmpty()) {
                return list;
            }
            for (String part : splitTopLevel(body)) {
                Object element = parse(part);
                if (element != null) {
                    list.add(String.valueOf(element));
                }
            }
            return list;
        }
        if ("true".equalsIgnoreCase(value)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(value)) {
            return Boolean.FALSE;
        }
        try {
            if (value.indexOf('.') >= 0 || value.indexOf('e') >= 0 || value.indexOf('E') >= 0) {
                return Double.parseDouble(value);
            }
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return value;
        }
    }

    private static List<String> splitTopLevel(String body) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inString = false;
        boolean escaped = false;
        int depth = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (inString) {
                current.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
                current.append(c);
            } else if (c == '[') {
                depth++;
                current.append(c);
            } else if (c == ']') {
                depth--;
                current.append(c);
            } else if (c == ',' && depth == 0) {
                parts.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            parts.add(current.toString().trim());
        }
        return parts;
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                switch (c) {
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    default -> out.append(c);
                }
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String quote(String text) {
        if (text == null) {
            return "\"\"";
        }
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + '"';
    }

    public static final class Builder {
        private final List<Entry<?>> entries = new ArrayList<>();
        private final List<String> path = new ArrayList<>();
        private final List<String> pendingComments = new ArrayList<>();

        public Builder push(String section) {
            path.add(section);
            return this;
        }

        public Builder pop() {
            if (!path.isEmpty()) {
                path.remove(path.size() - 1);
            }
            return this;
        }

        public Builder comment(String comment) {
            pendingComments.add(comment == null ? "" : comment);
            return this;
        }

        public Builder comment(String... comments) {
            if (comments != null) {
                for (String comment : comments) {
                    pendingComments.add(comment == null ? "" : comment);
                }
            }
            return this;
        }

        private <T> Entry<T> entry(String name, Kind kind, T defaultValue, Predicate<Object> predicate) {
            Entry<T> entry = new Entry<>(String.join(".", path), name, kind, defaultValue, pendingComments, predicate);
            entries.add(entry);
            pendingComments.clear();
            return entry;
        }

        public ConfigValue<String> define(String name, String defaultValue) {
            return new ConfigValue<>(entry(name, Kind.STRING, defaultValue, null));
        }

        public BooleanValue define(String name, boolean defaultValue) {
            return new BooleanValue(entry(name, Kind.BOOLEAN, defaultValue, null));
        }

        public IntValue defineInRange(String name, int defaultValue, int min, int max) {
            Entry<Integer> entry = entry(name, Kind.INT, defaultValue, null);
            entry.min = min;
            entry.max = max;
            return new IntValue(entry);
        }

        public LongValue defineInRange(String name, long defaultValue, long min, long max) {
            Entry<Long> entry = entry(name, Kind.LONG, defaultValue, null);
            entry.min = min;
            entry.max = max;
            return new LongValue(entry);
        }

        public DoubleValue defineInRange(String name, double defaultValue, double min, double max) {
            Entry<Double> entry = entry(name, Kind.DOUBLE, defaultValue, null);
            entry.doubleMin = min;
            entry.doubleMax = max;
            return new DoubleValue(entry);
        }

        @SuppressWarnings("unchecked")
        public ConfigValue<List<? extends String>> defineList(
                String name,
                List<? extends String> defaultValue,
                Supplier<? extends String> elementSupplier,
                Predicate<Object> elementPredicate) {
            List<String> defaultCopy = new ArrayList<>();
            if (defaultValue != null) {
                defaultCopy.addAll(defaultValue);
            }
            Entry<List<? extends String>> entry = (Entry<List<? extends String>>) (Entry<?>) entry(
                    name, Kind.LIST, List.copyOf(defaultCopy), elementPredicate);
            entry.listElementSupplier = elementSupplier;
            return new ConfigValue<>(entry);
        }

        public <T> Pair<T, EcoConfigSpec> configure(Function<Builder, T> factory) {
            T value = factory.apply(this);
            EcoConfigSpec spec = new EcoConfigSpec(entries);
            return Pair.of(value, spec);
        }
    }

    private enum Kind {
        STRING, BOOLEAN, INT, LONG, DOUBLE, LIST
    }

    private static final class Entry<T> {
        final String section;
        final String name;
        final String fullPath;
        final Kind kind;
        final T defaultValue;
        final List<String> comment;
        final Predicate<Object> predicate;
        T value;
        long min = Long.MIN_VALUE;
        long max = Long.MAX_VALUE;
        double doubleMin = -Double.MAX_VALUE;
        double doubleMax = Double.MAX_VALUE;
        Supplier<? extends String> listElementSupplier;
        EcoConfigSpec owner;

        Entry(String section, String name, Kind kind, T defaultValue, List<String> comment, Predicate<Object> predicate) {
            this.section = section == null || section.isEmpty() ? null : section;
            this.name = name;
            this.fullPath = this.section == null ? name : this.section + "." + name;
            this.kind = kind;
            this.defaultValue = defaultValue;
            this.value = defaultValue;
            this.comment = new ArrayList<>(comment);
            this.predicate = predicate;
        }

        @SuppressWarnings("unchecked")
        void read(String raw) {
            try {
                Object parsed = parse(raw);
                switch (kind) {
                    case STRING -> {
                        String text = String.valueOf(parsed);
                        if (defaultValue instanceof String) {
                            value = (T) text;
                        }
                    }
                    case BOOLEAN -> {
                        if (parsed instanceof Boolean bool) {
                            value = (T) bool;
                        } else if (parsed instanceof String text) {
                            value = (T) Boolean.valueOf(text);
                        }
                    }
                    case INT -> number(parsed).ifPresent(number -> {
                        long clamped = Math.max(min, Math.min(max, number.longValue()));
                        value = (T) Integer.valueOf((int) clamped);
                    });
                    case LONG -> number(parsed).ifPresent(number -> {
                        long clamped = Math.max(min, Math.min(max, number.longValue()));
                        value = (T) Long.valueOf(clamped);
                    });
                    case DOUBLE -> number(parsed).ifPresent(number -> {
                        double d = Math.max(doubleMin, Math.min(doubleMax, number.doubleValue()));
                        value = (T) Double.valueOf(d);
                    });
                    case LIST -> {
                        List<String> result = new ArrayList<>();
                        if (parsed instanceof List<?> list) {
                            for (Object element : list) {
                                if (predicate == null || predicate.test(element)) {
                                    result.add(String.valueOf(element));
                                }
                            }
                        } else if (parsed instanceof String single) {
                            result.add(single);
                        }
                        value = (T) List.copyOf(result);
                    }
                }
            } catch (Throwable error) {
                LOG.warn("配置项 {} 解析失败（{}），保留默认值", fullPath, error.toString());
            }
        }

        private static Optional<Number> number(Object object) {
            if (object instanceof Number number) {
                return Optional.of(number);
            }
            if (object instanceof String text) {
                try {
                    return Optional.of(Double.parseDouble(text.trim()));
                } catch (NumberFormatException ignored) {
                }
            }
            return Optional.empty();
        }

        String formatted() {
            Object current = value;
            if (current instanceof String text) {
                return quote(text);
            }
            if (current instanceof Boolean bool) {
                return bool.toString();
            }
            if (current instanceof Number number) {
                if (current instanceof Double || current instanceof Float) {
                    return Double.toString(number.doubleValue());
                }
                return number.toString();
            }
            if (current instanceof List<?> list) {
                StringBuilder out = new StringBuilder("[");
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) {
                        out.append(", ");
                    }
                    out.append(quote(String.valueOf(list.get(i))));
                }
                return out.append(']').toString();
            }
            return "\"\"";
        }
    }

    public static class ConfigValue<T> {
        final Entry<T> entry;

        ConfigValue(Entry<T> entry) {
            this.entry = entry;
        }

        public T get() {
            return entry.value;
        }

        public void set(T value) {
            entry.value = value;
        }

        public T getDefault() {
            return entry.defaultValue;
        }
    }

    public static final class BooleanValue extends ConfigValue<Boolean> {
        BooleanValue(Entry<Boolean> entry) {
            super(entry);
        }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        IntValue(Entry<Integer> entry) {
            super(entry);
        }
    }

    public static final class LongValue extends ConfigValue<Long> {
        LongValue(Entry<Long> entry) {
            super(entry);
        }
    }

    public static final class DoubleValue extends ConfigValue<Double> {
        DoubleValue(Entry<Double> entry) {
            super(entry);
        }
    }
}
