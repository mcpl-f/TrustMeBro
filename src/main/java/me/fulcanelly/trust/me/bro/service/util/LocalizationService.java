package me.fulcanelly.trust.me.bro.service.util;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Texts from {@code locales/<language>.yml}. A key is looked up in the language
 * of this instance, then in {@code default-locale}, then in English.
 *
 * <p>
 * The shared instance speaks {@code default-locale}. Text shown to a Minecraft
 * player must come from {@link #forRecipient}.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class LocalizationService {

    private static final String DEFAULT_LOCALE = "ru";
    private static final String FALLBACK_LOCALE = "en";
    private static final List<String> SHIPPED_LOCALES = List.of("en", "ru");

    private final Map<String, FileConfiguration> locales;
    private final String defaultLocale;
    private final String locale;

    public LocalizationService(Plugin plugin) {
        String configured = plugin.getConfig()
                .getString("default-locale", DEFAULT_LOCALE);
                
        locales = SHIPPED_LOCALES.stream()
                .collect(Collectors.toUnmodifiableMap(Function.identity(), name -> load(plugin, name)));
        defaultLocale = configured.isBlank() ? DEFAULT_LOCALE : language(configured);
        locale = defaultLocale;
    }

    /**
     * Texts in the client language of a player; the console gets
     * {@code default-locale}.
     */
    public LocalizationService forRecipient(CommandSender recipient) {
        if (!(recipient instanceof Player player)) {
            return this;
        }
        return new LocalizationService(locales, defaultLocale, language(player.getLocale()));
    }

    public String format(String key, Object... placeholders) {
        String message = Stream.of(locale, defaultLocale, FALLBACK_LOCALE)
                .map(locales::get)
                .filter(file -> file != null)
                .map(file -> file.getString(key))
                .filter(text -> text != null)
                .findFirst()
                .orElse(key);

        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            message = message.replace("{" + placeholders[i] + "}", String.valueOf(placeholders[i + 1]));
        }
        return message;
    }

    private static FileConfiguration load(Plugin plugin, String locale) {
        try (InputStream stream = plugin.getResource("locales/" + locale + ".yml")) {
            if (stream == null) {
                return new YamlConfiguration();
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new YamlConfiguration();
        }
    }

    /** {@code ru_RU}, {@code ru-ru} and {@code ru} all mean {@code ru}. */
    private static String language(String locale) {
        return locale.toLowerCase(Locale.ROOT).split("[_-]", 2)[0];
    }
}
