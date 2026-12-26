package pl.petowner;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class Settings {
    enum Option {
        MOB_OWNER("petowner", "Owner labels", "true"),
        PET_FINDER("petfinder", "Pet notifications", "true"),
        TAG_DISTANCE("tag-distance", "Label range (blocks)", "48", 8, 128),
        TAG_SCALE("tag-scale", "Label size (%)", "100", 50, 180),
        TAG_OWN("tag-own", "Labels for your own pets", "true"),
        FINDER_DISTANCE("finder-distance", "Alert range (0 = server range)", "0", 0, 256),
        FINDER_OWN("finder-own", "Alerts for your own pets", "false"),
        COOLDOWN("cooldown", "Delay between alerts (s)", "90", 0, 3600),
        ALERTS("alerts", "Notification channel", "toast", "toast", "chat", "both"),
        HUD_X("hud-x", "HUD position X", "1000", 0, 1000),
        HUD_Y("hud-y", "HUD position Y", "0", 0, 1000),
        PRIORITY_SOUND("priority-sound", "Priority alert sound", "true"),
        LOOKUP("mojang-lookup", "Mojang UUID lookup", "true"),
        SKINS("skins", "Show skins in profile", "true"),
        OBSERVATIONS("save-observations", "Save pet positions", "true");

        final String key;
        final String label;
        final String defaultValue;
        final List<String> choices;
        final int min;
        final int max;

        Option(String key, String label, String defaultValue) {
            this(key, label, defaultValue, "true", "false");
        }

        Option(String key, String label, String defaultValue, String... choices) {
            this.key = key;
            this.label = label;
            this.defaultValue = defaultValue;
            this.choices = List.of(choices);
            min = 0;
            max = 0;
        }

        Option(String key, String label, String defaultValue, int min, int max) {
            this.key = key;
            this.label = label;
            this.defaultValue = defaultValue;
            this.min = min;
            this.max = max;
            choices = List.of();
        }

        String validate(String input) {
            if (!choices.isEmpty()) {
                String value = input.toLowerCase(Locale.ROOT);
                if (choices.contains(value)) {
                    return value;
                }
                throw new IllegalArgumentException("Allowed: " + String.join(", ", choices));
            }
            try {
                int value = Integer.parseInt(input);
                if (value >= min && value <= max) {
                    return Integer.toString(value);
                }
            } catch (NumberFormatException ignored) {
            }
            throw new IllegalArgumentException("Enter a number from " + min + " do " + max + ".");
        }

        static Option find(String key) {
            for (Option option : values()) {
                if (option.key.equalsIgnoreCase(key)) {
                    return option;
                }
            }
            throw new IllegalArgumentException("Unknown setting: " + key);
        }
    }

    Map<String, String> values = new LinkedHashMap<>();

    String get(Option option) {
        return values.getOrDefault(option.key, option.defaultValue);
    }

    boolean enabled(Option option) {
        return Boolean.parseBoolean(get(option));
    }

    int number(Option option) {
        return Integer.parseInt(get(option));
    }

    void set(Option option, String value) {
        values.put(option.key, option.validate(value));
    }

    void validateLoadedValues() {
        Map<String, String> saved = values == null ? Map.of() : values;
        values = new LinkedHashMap<>();
        for (Option option : Option.values()) {
            String fallback = option == Option.MOB_OWNER
                    ? saved.getOrDefault("mobowner", option.defaultValue) : option.defaultValue;
            String value = saved.getOrDefault(option.key, fallback);
            try {
                set(option, value == null ? option.defaultValue : value);
            } catch (IllegalArgumentException ignored) {
                values.put(option.key, option.defaultValue);
            }
        }
    }

    Settings snapshot() {
        Settings copy = new Settings();
        copy.values = new LinkedHashMap<>(values);
        return copy;
    }
}
