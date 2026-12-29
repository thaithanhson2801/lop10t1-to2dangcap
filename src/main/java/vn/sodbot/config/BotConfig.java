package vn.sodbot.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.List;

public final class BotConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private String bannerUrl = "";
    private String serverName = "SOD";
    private String rulesTitle = "Nội quy máy chủ";
    private String rulesMarkdown = "## Nội quy máy chủ\n\nHãy tôn trọng mọi người và làm theo hướng dẫn của quản trị viên.";
    private String termsUrl = "https://discord.com/terms";
    private String privacyUrl = "https://discord.com/privacy";
    private List<String> ticketManagerRoleIds = List.of();
    private String ticketCategoryId = "";
    private String ticketClosedCategoryId = "";
    private boolean resetOnFail;

    public static BotConfig load(Path path) throws IOException {
        if (Files.notExists(path)) {
            BotConfig defaults = new BotConfig();
            try (var writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                GSON.toJson(defaults, writer);
            }
            return defaults;
        }

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            BotConfig config = GSON.fromJson(reader, BotConfig.class);
            if (config == null) {
                throw new IOException("File " + path + " không chứa cấu hình JSON hợp lệ.");
            }
            config.validate();
            return config;
        } catch (JsonParseException exception) {
            throw new IOException("Không đọc được cấu hình trong " + path + ".", exception);
        }
    }

    private void validate() throws IOException {
        if (serverName == null || serverName.isBlank()) {
            throw new IOException("serverName trong config.json không được để trống.");
        }
        if (rulesTitle == null || rulesTitle.isBlank()) {
            throw new IOException("rulesTitle trong config.json không được để trống.");
        }
        if (rulesMarkdown == null || rulesMarkdown.isBlank()) {
            throw new IOException("rulesMarkdown trong config.json không được để trống.");
        }
        if (termsUrl == null || termsUrl.isBlank() || privacyUrl == null || privacyUrl.isBlank()) {
            throw new IOException("termsUrl và privacyUrl phải được khai báo trong config.json.");
        }
    }

    public String getBannerUrl() {
        return bannerUrl;
    }

    public String getServerName() {
        return serverName;
    }

    public String getRulesTitle() {
        return rulesTitle;
    }

    public String getRulesMarkdown() {
        return rulesMarkdown;
    }

    public String getTermsUrl() {
        return termsUrl;
    }

    public String getPrivacyUrl() {
        return privacyUrl;
    }

    public List<String> getTicketManagerRoleIds() {
        return ticketManagerRoleIds == null ? List.of()
                : ticketManagerRoleIds.stream()
                        .filter(roleId -> roleId != null && !roleId.isBlank())
                        .distinct()
                        .toList();
    }

    public String getTicketCategoryId() {
        return ticketCategoryId == null ? "" : ticketCategoryId.trim();
    }

    public String getTicketClosedCategoryId() {
        return ticketClosedCategoryId == null ? "" : ticketClosedCategoryId.trim();
    }

    public boolean isResetOnFail() {
        return resetOnFail;
    }

    public synchronized void updateTicketCategories(
            Path path, String newTicketCategoryId, String newTicketClosedCategoryId) throws IOException {
        JsonObject root;
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException("File " + path + " không chứa cấu hình JSON hợp lệ.");
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException exception) {
            throw new IOException("Không đọc được cấu hình trong " + path + ".", exception);
        }

        root.addProperty("ticketCategoryId", newTicketCategoryId);
        root.addProperty("ticketClosedCategoryId", newTicketClosedCategoryId);
        root.add("ticketManagerRoleIds", GSON.toJsonTree(List.of()));

        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
        }
        try {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }

        ticketCategoryId = newTicketCategoryId;
        ticketClosedCategoryId = newTicketClosedCategoryId;
        ticketManagerRoleIds = List.of();
    }
}
