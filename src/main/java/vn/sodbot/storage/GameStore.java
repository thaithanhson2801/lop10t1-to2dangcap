package vn.sodbot.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class GameStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Pattern TWO_SYLLABLES = Pattern.compile("[\\p{L}]+ [\\p{L}]+");
    private final Path file;

    public GameStore(Path file) {
        this.file = file;
    }

    public synchronized Data load() throws IOException {
        if (Files.notExists(file)) {
            Data empty = new Data();
            save(empty);
            return empty;
        }

        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Data data = GSON.fromJson(reader, Data.class);
            if (data == null) {
                throw new IOException("File " + file + " không chứa dữ liệu JSON hợp lệ.");
            }
            data.normalize();
            return data;
        } catch (JsonParseException exception) {
            throw new IOException("Không đọc được dữ liệu trò chơi trong " + file + ".", exception);
        }
    }

    public synchronized void save(Data data) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            GSON.toJson(data, writer);
        }
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static final class Data {
        public Map<String, String> channels = new LinkedHashMap<>();
        public Map<String, GameState> games = new LinkedHashMap<>();
        public Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();

        public Data copy() {
            Data copy = new Data();
            copy.channels.putAll(channels);
            for (Map.Entry<String, GameState> entry : games.entrySet()) {
                copy.games.put(entry.getKey(), entry.getValue().copy());
            }
            for (Map.Entry<String, Map<String, Integer>> entry : scores.entrySet()) {
                copy.scores.put(entry.getKey(), new HashMap<>(entry.getValue()));
            }
            return copy;
        }

        private void normalize() throws IOException {
            if (channels == null) {
                channels = new LinkedHashMap<>();
            }
            if (games == null) {
                games = new LinkedHashMap<>();
            }
            if (scores == null) {
                scores = new LinkedHashMap<>();
            }
            for (Map.Entry<String, GameState> entry : games.entrySet()) {
                GameState state = entry.getValue();
                if (state == null || state.currentWord == null
                        || !TWO_SYLLABLES.matcher(state.currentWord).matches() || state.streak < 0) {
                    throw new IOException("Dữ liệu ván chơi không hợp lệ.");
                }
                state.normalize();
            }
            for (Map<String, Integer> guildScores : scores.values()) {
                if (guildScores == null || guildScores.values().stream().anyMatch(score -> score == null || score < 0)) {
                    throw new IOException("Dữ liệu bảng điểm không hợp lệ.");
                }
            }
        }
    }

    public static final class GameState {
        public String currentWord;
        public String lastUserId;
        public int streak;
        public boolean finished;
        public Set<String> usedWords = new HashSet<>();

        public GameState copy() {
            GameState copy = new GameState();
            copy.currentWord = currentWord;
            copy.lastUserId = lastUserId;
            copy.streak = streak;
            copy.finished = finished;
            copy.usedWords = new HashSet<>(usedWords);
            return copy;
        }

        private void normalize() {
            if (usedWords == null) {
                usedWords = new HashSet<>();
            }
        }
    }
}
