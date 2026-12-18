import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared by both builds. Copy project notices and group vendored files by the
 * most specific module path (for example the individual AWS SDK modules). */
class PrepareNotices {
    private static final Set<String> NOTICES = Set.of("LICENSE", "LICENSE.txt", "LICENSE.md",
            "COPYING", "COPYRIGHT", "NOTICE", "NOTICE.txt", "PATENTS");

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args[0]);
        Path target = Files.createDirectories(Path.of(args[1]));
        Path licenses = root.resolve("licenses");
        Path vendor = root.resolve("transport/vendor");
        List<String> index = new ArrayList<>();
        for (String row : Files.readAllLines(licenses.resolve("components.tsv"))) {
            String[] columns = row.split("\t");
            if (columns.length != 3) throw new IOException("Invalid notice row: " + row);
            for (String name : columns[2].split(",")) {
                if (!name.matches("[a-zA-Z0-9.-]+\\.txt")) throw new IOException(name);
                Path file = licenses.resolve(name);
                if (Files.readString(file).isBlank()) throw new IOException("Empty " + file);
                Files.copy(file, target.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            index.add(row);
        }
        Map<String, String> versions = new LinkedHashMap<>();
        for (String line : Files.readAllLines(vendor.resolve("modules.txt"))) {
            if (!line.startsWith("# ")) continue;
            String[] fields = line.split(" ");
            if (fields.length != 3 || !fields[2].startsWith("v"))
                throw new IOException("Check vendor replacement: " + line);
            versions.put(fields[1], fields[2]);
        }
        if (versions.isEmpty()) throw new IOException("No vendor modules");
        Map<String, StringBuilder> groups = new LinkedHashMap<>();
        try (var files = Files.walk(vendor)) {
            for (Path file : files.filter(f -> NOTICES.contains(f.getFileName().toString()))
                    .filter(Files::isRegularFile).sorted().toList()) {
                String path = vendor.relativize(file).toString().replace('\\', '/');
                String module = versions.keySet().stream().filter(m -> path.startsWith(m + "/"))
                        .max(Comparator.comparingInt(String::length))
                        .orElseThrow(() -> new IOException("Unattributed notice: " + path));
                String body = Files.readString(file);
                if (body.isBlank()) throw new IOException("Empty " + path);
                groups.computeIfAbsent(module, m -> new StringBuilder()).append("--- ")
                        .append(path).append(" ---\n\n").append(body).append("\n\n");
            }
        }
        int count = 0;
        for (var module : versions.entrySet()) {
            String path = module.getKey();
            StringBuilder notices = groups.get(path);
            if (notices == null || !notices.toString().matches("(?s).*--- .*/(LICENSE(\\.txt|\\.md)?|COPYING) ---.*"))
                throw new IOException("Missing license: " + path);
            String file = "module-" + (++count) + ".txt";
            Files.writeString(target.resolve(file), notices);
            String title = path.replaceFirst("^github.com/", "")
                    .replaceFirst("^gitlab.torproject.org/.*/pluggable-transports/", "");
            index.add(title + "\t" + module.getValue() + " · Lyrebird\t" + file);
        }
        Files.write(target.resolve("index.tsv"), index);
        System.out.println("Third-party notices: " + index.size() + " entries");
    }
}
