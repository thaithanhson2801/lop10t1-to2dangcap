package vn.sodbot.game;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

public final class WordDictionary {
    private static final Logger LOGGER = LoggerFactory.getLogger(WordDictionary.class);
    private static final Gson GSON = new Gson();
    private static final Pattern TWO_SYLLABLES = Pattern.compile("[\\p{L}]+ [\\p{L}]+");
    private final List<String> words;
    private final List<String> startWords;
    private final Map<String, List<String>> wordsByFirstSyllable;

    private WordDictionary(List<String> words) {
        this.words = List.copyOf(words);
        Map<String, List<String>> indexedWords = new HashMap<>();
        for (String word : words) {
            indexedWords.computeIfAbsent(firstSyllable(word), ignored -> new ArrayList<>()).add(word);
        }
        this.wordsByFirstSyllable = indexedWords.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
        List<String> playableStarts = words.stream()
                .filter(word -> hasUnusedSuccessor(word, Set.of(word)))
                .toList();
        this.startWords = playableStarts;
    }

    public static WordDictionary load(Path path) throws IOException {
        if (Files.notExists(path)) {
            List<String> sample = List.of(
                    "quê hương", "hương vị", "vị trí", "trí tuệ", "tuệ giác",
                    "hoa sen", "sen đá", "đá bóng", "bóng đá", "đá quý", "quý giá",
                    "mùa xuân", "xuân sắc", "sắc màu", "màu sắc", "sắc thái",
                    "bình minh", "minh mẫn", "mẫn cán", "gia đình", "đình công",
                    "đất nước", "nước nhà", "nhà cửa", "cửa sổ", "sổ sách",
                    "bầu trời", "trời xanh", "xanh tươi", "ánh sáng", "sáng tạo",
                    "tình bạn", "bạn bè", "bè bạn", "cuộc sống", "sống động",
                    "cánh đồng", "đồng quê", "con đường", "đường phố", "phố phường",
                    "mặt trời", "thời gian", "gian nan", "văn hóa", "hóa học",
                    "kiến thức", "thức ăn", "trái tim", "tim mạch", "phong cảnh",
                    "cảnh đẹp", "bánh mì", "mì gói", "lời nói", "nói chuyện",
                    "hoa quả", "quả bóng", "bóng chuyền", "chuyền tay", "tay nghề",
                    "sách vở", "vở kịch", "kịch bản", "bản đồ", "đồ chơi",
                    "chơi đẹp", "đẹp đẽ", "đẽo gọt", "gọt giũa", "giũa móng",
                    "công viên", "viên mãn", "mãn nguyện", "nguyện vọng", "vọng cổ",
                    "cổ tích", "tích cực", "cực kỳ", "kỳ vọng", "vọng tưởng",
                    "tưởng tượng");
            try (var writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                GSON.toJson(sample, writer);
            }
            LOGGER.info("Đã tạo từ điển mẫu tại {}", path.toAbsolutePath());
        }

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            List<String> words = GSON.fromJson(reader, new TypeToken<List<String>>() { }.getType());
            if (words == null || words.isEmpty()) {
                throw new IOException("Từ điển " + path + " đang trống hoặc không đúng định dạng.");
            }
            if (words.stream().anyMatch(java.util.Objects::isNull)) {
                throw new IOException("Từ điển " + path + " không được chứa giá trị null.");
            }
            List<String> normalized = words.stream().map(WordDictionary::normalize).distinct().toList();
            for (String word : normalized) {
                if (!TWO_SYLLABLES.matcher(word).matches()) {
                    throw new IOException("Từ không hợp lệ trong " + path + ": \"" + word + "\".");
                }
            }
            WordDictionary dictionary = new WordDictionary(normalized);
            if (dictionary.startWords.isEmpty()) {
                throw new IOException("Từ điển " + path + " cần có ít nhất một cặp từ nối tiếp được.");
            }
            return dictionary;
        } catch (JsonParseException exception) {
            throw new IOException("Không đọc được từ điển trong " + path + ".", exception);
        }
    }

    public boolean contains(String word) {
        return words.contains(word);
    }

    public String randomWord() {
        return startWords.get(ThreadLocalRandom.current().nextInt(startWords.size()));
    }

    public boolean hasUnusedSuccessor(String word, Set<String> usedWords) {
        return wordsByFirstSyllable.getOrDefault(lastSyllable(word), List.of()).stream()
                .anyMatch(candidate -> !usedWords.contains(candidate));
    }

    private static String firstSyllable(String word) {
        return word.substring(0, word.indexOf(' '));
    }

    private static String lastSyllable(String word) {
        return word.substring(word.indexOf(' ') + 1);
    }

    public static String normalize(String word) {
        return Normalizer.normalize(word, Normalizer.Form.NFC)
                .toLowerCase(Locale.forLanguageTag("vi"))
                .trim()
                .replaceAll("\\s+", " ");
    }

    public static boolean isTwoSyllableWord(String word) {
        return word != null && TWO_SYLLABLES.matcher(word).matches();
    }
}
