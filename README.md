![preview](pet.jpg)

# PetOwner · Fabric 1.21.11

A client-side mod for Minecraft Java 1.21.11. Put the PetOwner JAR and Fabric API into the `mods` folder of your Fabric instance. Java 21 is enough to play.

- **MobOwner** shows the owner above a pet, keeping its regular nametag.
- **PetFinder** groups new detections by owner and species. A range of `0` means all entities received from the server. The blacklist highlights alerts from selected players.
- **Profile** shows the UUID, skin, saved nicks and visits, plus the latest and earlier pet positions. Nick dates are observation dates.

Vanilla Minecraft syncs the owner for, among others, wolves, cats, parrots and boats. Horses and other animals from the `AbstractHorse` family report their tamed state without the owner's UUID. They can be attributed in singleplayer from the local game server; on an external server the client alone cannot determine their owner.

## Commands

Commands use the `&` prefix, work locally, and support Tab autocompletion.

| Command | Description |
|---|---|
| `&help` | Help and examples |
| `&toggle petowner` / `&toggle petfinder` | Toggle owner labels or notifications |
| `&profile <nick or UUID>` | Open a profile, also by a saved old nick |
| `&stats` | Show module state, database counters and the Mojang queue |
| `&blacklist` | Open the alert list; `add <nick or UUID>`, `remove <nick or UUID>` and `list` are also available |
| `&hud` / `&config hud` | Open the HUD editor and drag PetFinder notifications |
| `&config` | Open settings; `list`, `get <option>` and `set <option> <value>` also work from chat |

Examples: `&config set alerts both`, `&config set tag-distance 64`, `&config set mojang-lookup false`. Profiles, observations, the blacklist and the skin cache are stored locally in `config/petowner/`. The lookup is only needed when the client does not know the nick assigned to a UUID.

## Building

Use JDK 25 to run Gradle/Loom. The project uses a Java 21 toolchain to compile. On Windows run `.\gradlew.bat build`; the JAR to install ends up in `build/libs/` (without the `-sources` suffix).

## Credits

- **keplerqq** — author

## License

MIT
