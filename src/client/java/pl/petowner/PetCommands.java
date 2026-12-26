package pl.petowner;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

final class PetCommands {
    private final PetOwnerClient mod;
    private final CommandDispatcher<PetOwnerClient> dispatcher = new CommandDispatcher<>();

    PetCommands(PetOwnerClient mod) {
        this.mod = mod;
        dispatcher.register(literal("help").executes(context -> help()));
        dispatcher.register(literal("toggle")
                .then(literal("petowner").executes(context -> toggle(Settings.Option.MOB_OWNER)))
                .then(literal("petfinder").executes(context -> toggle(Settings.Option.PET_FINDER))));
        dispatcher.register(literal("profile").then(playerArgument()
                .executes(context -> profile(StringArgumentType.getString(context, "player")))));
        dispatcher.register(literal("stats").executes(context -> stats()));
        dispatcher.register(literal("hud").executes(context -> openHud()));
        dispatcher.register(literal("hudeditor").executes(context -> openHud()));
        dispatcher.register(literal("blacklist")
                .executes(context -> openBlacklist())
                .then(literal("add").then(playerArgument().executes(context -> watch(context, true))))
                .then(literal("remove").then(playerArgument().executes(context -> watch(context, false))))
                .then(literal("list").executes(context -> listWatches())));
        dispatcher.register(literal("config").executes(context -> {
            mod.open(() -> new ControlScreen(mod, ControlScreen.Page.SETTINGS));
            return 1;
        }).then(literal("hud").executes(context -> openHud()))
          .then(literal("list").executes(context -> listSettings()))
          .then(literal("get").then(settingArgument().executes(context -> {
              Settings.Option option = Settings.Option.find(StringArgumentType.getString(context, "option"));
              mod.info(option.key + " = " + mod.settings.get(option));
              return 1;
          })))
          .then(literal("set").then(settingArgument().then(
              argument("value").suggests((context, builder) -> {
                  try {
                      Settings.Option option = Settings.Option.find(StringArgumentType.getString(context, "option"));
                      return SharedSuggestionProvider.suggest(option.choices.isEmpty()
                              ? List.of(mod.settings.get(option), option.defaultValue) : option.choices, builder);
                  } catch (IllegalArgumentException invalid) {
                      return builder.buildFuture();
                  }
              }).executes(context -> {
                  Settings.Option option = Settings.Option.find(StringArgumentType.getString(context, "option"));
                  mod.configure(option, StringArgumentType.getString(context, "value"));
                  mod.info(option.label + ": " + mod.settings.get(option));
                  return 1;
              })))));
    }

    private static LiteralArgumentBuilder<PetOwnerClient> literal(String value) {
        return LiteralArgumentBuilder.literal(value);
    }

    private static RequiredArgumentBuilder<PetOwnerClient, String> argument(String name) {
        return RequiredArgumentBuilder.argument(name, StringArgumentType.word());
    }

    private RequiredArgumentBuilder<PetOwnerClient, String> playerArgument() {
        return argument("player").suggests((context, builder) ->
                SharedSuggestionProvider.suggest(mod.database.nicknames(), builder));
    }

    private static RequiredArgumentBuilder<PetOwnerClient, String> settingArgument() {
        return argument("option").suggests((context, builder) -> SharedSuggestionProvider.suggest(
                Arrays.stream(Settings.Option.values()).map(option -> option.key), builder));
    }

    void execute(String message) {
        if (message.equals("&")) {
            help();
            return;
        }
        try {
            StringReader reader = new StringReader(message);
            reader.skip();
            dispatcher.execute(reader, mod);
        } catch (CommandSyntaxException invalid) {
            mod.error("Unknown or incomplete command. Type &help to see examples.");
        } catch (IllegalArgumentException invalid) {
            mod.error(invalid.getMessage());
        }
    }

    CompletableFuture<Suggestions> completions(String message, int cursor) {
        if (cursor < 1) {
            return Suggestions.empty();
        }
        StringReader reader = new StringReader(message);
        reader.skip();
        return dispatcher.getCompletionSuggestions(dispatcher.parse(reader, mod), cursor);
    }

    private int help() {
        MutableComponent text = Component.empty()
                .append(suggest("&toggle petowner", "&toggle petowner")).append(" / ")
                .append(suggest("&toggle petfinder", "&toggle petfinder")).append(" — toggle modules\n")
                .append(suggest("&profile <nick or UUID>", "&profile ")).append(" — player profile\n")
                .append(suggest("&stats", "&stats")).append(" — mod and database state\n")
            .append(suggest("&blacklist", "&blacklist")).append(" — priority alerts\n")
                .append(suggest("&hud", "&hud")).append(" — move notifications on screen\n")
                .append(suggest("&config", "&config")).append(" — mod settings\n")
                .append(Component.literal("Press Tab to autocomplete the command.").withStyle(ChatFormatting.DARK_GRAY));
        mod.chat(text);
        return 1;
    }

    private static Component suggest(String label, String command) {
        return Component.literal(label).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent.SuggestCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Insert into chat"))));
    }

    private int toggle(Settings.Option option) {
        boolean enabled = !mod.settings.enabled(option);
        mod.configure(option, Boolean.toString(enabled));
        mod.info(option.label + ": " + (enabled ? "enabled" : "disabled"));
        return 1;
    }

    private int profile(String input) {
        List<UUID> profiles = mod.findProfiles(input);
        if (profiles.isEmpty()) {
            mod.error("No saved profile: " + input + ". Check the nick or provide a UUID.");
            return 0;
        }
        if (profiles.size() > 1) {
            showAmbiguous(input, profiles);
            return 0;
        }
        UUID uuid = profiles.getFirst();
        mod.network.need(uuid, mod.server());
        mod.open(() -> new ProfileScreen(mod, uuid));
        return 1;
    }

    private int stats() {
        long paused = mod.database.lookupPausedUntil;
        mod.info("MobOwner: " + state(Settings.Option.MOB_OWNER) + " · PetFinder: " + state(Settings.Option.PET_FINDER)
                + "\nProfile: " + mod.database.profiles.size() + " · Pets in database: " + mod.database.petCount()
                + " · Blacklist: " + mod.database.watches.size()
                + "\nMojang: " + state(Settings.Option.LOOKUP) + " · Queued: " + mod.network.pending()
                + (paused > System.currentTimeMillis() ? " · Paused until " + PetOwnerClient.date(paused) : ""));
        return 1;
    }

    private String state(Settings.Option option) {
        return mod.settings.enabled(option) ? "ON" : "OFF";
    }

    private int openBlacklist() {
        mod.open(() -> new ControlScreen(mod, ControlScreen.Page.BLACKLIST));
        return 1;
    }

    private int openHud() {
        mod.open(() -> new HudEditorScreen(mod, null));
        return 1;
    }

    private int watch(com.mojang.brigadier.context.CommandContext<PetOwnerClient> context, boolean add) {
        String input = StringArgumentType.getString(context, "player");
        mod.info(updateWatch(input, add));
        return 1;
    }

    String updateWatch(String input, boolean add) {
        List<UUID> matches = mod.findProfiles(input);
        if (matches.size() > 1) {
            throw new IllegalArgumentException("Ambiguous nick. Open &profile " + input
                    + " and use the UUID of the correct player.");
        }
        UUID uuid = matches.isEmpty() ? null : matches.getFirst();
        if (add) {
            if (uuid == null && !ProfileNetwork.validName(input)) {
                throw new IllegalArgumentException("Provide a Minecraft nick or a full UUID.");
            }
            mod.database.addWatch(input, uuid, mod.server());
            mod.saveDatabase();
            return "Priority alerts: " + input + (uuid == null ? " (waiting for UUID resolution)." : ".");
        }
        int removed = mod.database.removeWatch(input, uuid, mod.server());
        mod.saveDatabase();
        return removed == 0 ? "No such entry: " + input : "Removed from blacklist: " + input;
    }

    private void showAmbiguous(String name, List<UUID> profiles) {
        MutableComponent message = Component.literal("The nick '" + name + "' matches multiple profiles. Pick a UUID:")
                .withStyle(ChatFormatting.YELLOW);
        profiles.stream().limit(8).forEach(uuid -> message.append("\n")
                .append(suggest(mod.displayName(uuid) + " · " + uuid, "&profile " + uuid)));
        mod.chat(message);
    }

    private int listWatches() {
        if (mod.database.watches.isEmpty()) {
            mod.info("Alert list is empty. Add a player: &blacklist add <nick>");
            return 1;
        }
        String entries = mod.database.watches.stream().map(watch -> watch.uuid() == null
                ? watch.name() + " (pending)" : mod.displayName(watch.uuid())).collect(Collectors.joining(", "));
        mod.info("Alert list: " + entries);
        return 1;
    }

    private int listSettings() {
        String values = Arrays.stream(Settings.Option.values())
                .map(option -> option.key + " = " + mod.settings.get(option)).collect(Collectors.joining("\n"));
        mod.info("Settings (&config set <option> <value>):\n" + values);
        return 1;
    }
}
