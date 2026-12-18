package net.torroutes;

import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The index and all documents are packaged together. No remote lookup is needed. */
final class NoticeCatalog {
    private static final String PATH = "notices/";

    static final class Entry {
        final String title, detail;
        final String[] files;

        Entry(String row) throws IOException {
            String[] fields = row.split("\t", -1);
            if (fields.length != 3 || fields[0].trim().isEmpty() || fields[1].trim().isEmpty()) {
                throw new IOException("Invalid notice entry");
            }
            title = fields[0];
            detail = fields[1];
            files = fields[2].split(",", -1);
            for (String file : files) {
                if (!file.matches("[A-Za-z0-9.-]+\\.txt")) throw new IOException("Invalid notice file");
            }
        }

        boolean matches(String query) {
            String key = query.trim().toLowerCase(Locale.ROOT);
            return title.toLowerCase(Locale.ROOT).contains(key) || detail.toLowerCase(Locale.ROOT).contains(key);
        }

        List<String> read(AssetManager assets) throws IOException {
            List<String> result = new ArrayList<>();
            for (String file : files) {
                try (BufferedReader in = reader(assets.open(PATH + file))) {
                    splitText(in, result);
                }
            }
            return result;
        }
    }

    static List<Entry> entries(AssetManager assets) throws IOException {
        List<Entry> results = new ArrayList<>();
        try (BufferedReader in = reader(assets.open(PATH + "index.tsv"))) {
            for (String line; (line = in.readLine()) != null;) results.add(new Entry(line));
        }
        if (results.isEmpty()) throw new IOException("Empty license list");
        return results;
    }

    private static BufferedReader reader(InputStream input) {
        return new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    // Split long documents at line boundaries so the list only lays out visible text.
    static void splitText(BufferedReader in, List<String> out) throws IOException {
        int start = out.size();
        StringBuilder block = new StringBuilder();
        for (String line; (line = in.readLine()) != null;) {
            block.append(line).append('\n');
            if (block.length() >= 2200 || (block.length() >= 1200 && line.trim().isEmpty())) {
                out.add(block.toString());
                block.setLength(0);
            }
        }
        if (block.length() > 0) out.add(block.toString());
        if (out.size() == start) throw new IOException("Empty license document");
    }
}
