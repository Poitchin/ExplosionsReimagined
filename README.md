<p align="center"><img src="docs/banner.png" alt="Explosions Reimagined" width="800"></p>

<p align="center">
  <b>Explosions that look, sound, and feel as powerful as they should.</b>
</p>

<div align="center">

[![Minecraft 26.3](https://img.shields.io/badge/Minecraft-26.3-62B47A?style=flat-square)](#installation) [![Fabric](https://img.shields.io/badge/Loader-Fabric-DBD0B4?style=flat-square)](#installation) [![NeoForge](https://img.shields.io/badge/Loader-NeoForge-D7742F?style=flat-square)](#installation) [![MIT License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

</div>

---

Explosions Reimagined overhauls Minecraft explosions with richer visuals, distance-delayed audio, camera shake, underwater effects, rounded craters, and mushroom clouds.

**Vanilla balance stays intact:** damage, knockback, drops, and block counts match vanilla. Extra destruction options are off by default.

<p align="center"><img src="docs/tnt.webp" alt="The same TNT blast in vanilla and with Explosions Reimagined, side by side" width="800"></p>

## Features

- **Visuals & audio:** Flash, fireball rising into a cooling smoke plume, burning fragments, crater smoulder, soot and glowing embers left on the ground, shockwave-swept ground dust, flying debris, creepers that burst into their parts, and a mist shockwave. Distance-delayed sound (muffled by walls) with synced camera shake. Fire and dust travel down tunnels, and blasts are seen and heard far beyond vanilla's 64-block range (up to 288 blocks for TNT, and up to 720 blocks for huge blasts).
- **In the air:** High up, blasts burst evenly in every direction, without ground dust or a stem under the mushroom cloud. The closer to the ground, the more of both.
- **Underwater:** A bubble of white water that bursts open and collapses in on itself, rising bubbles, bottom silt, and a surface that swells up before spray breaks through it and rolls out as a wave. Large underwater blasts throw up tall water plumes and a surface condensation dome; deep blasts surface later as foam, while flash dims blue and sound loses its crack.

<p align="center">
  <img src="docs/wave.webp" alt="TNT going off under water: the surface swells up, spray breaks through and a wave rolls out" width="800"><br>
  <sub>TNT under water, with Complementary Reimagined shaders</sub>
</p>

- **Natural craters:** Rounded bowls that reach further along tunnels and less into walls.
- **Chains & high-power blasts:** Nearby blasts merge into a single escalating explosion. Large chains (~27+ TNT) or single blasts with power ≥ 12 scale up with a full flash, shockwave, rolling rumble, extended camera shake, and a rolling mushroom cloud under open sky—capped to stay playable.

<p align="center">
  <img src="docs/mushroom_cloud.webp" alt="A power 16 blast throwing up a mushroom cloud" width="800"><br>
  <sub>A single blast at power 16</sub>
</p>

### Blast types

Cosmetic differences only—gameplay is unchanged:

| Source | Effect |
| --- | --- |
| TNT | Default blast |
| Creeper | Quicker pop, less fire, grey-green smoke |
| Charged creeper | Blue-green fire, blue-white flash, stronger shockwave, lightning crack |
| End crystal | Violet fire, wide pink flash, strongest shockwave, breaking crystal |
| Respawn anchor | Long-burning violet fire, dark smoke |
| Bed | Most fire, longest burn, thick black smoke |
| Ghast fireball | Mostly fire and sparks |
| Wither & skulls | Blue-green fire, black smoke |
| Sulfur cube | Thick yellow smoke |

Wind charges and modded explosions with custom sounds keep their own effects.

## Installation

Download the jar for your loader from [Releases](https://github.com/Poitchin/ExplosionsReimagined/releases) and put it in `mods`. Requires **Minecraft 26.3**.

- **Fabric:** Fabric Loader 0.20.1+ and [Fabric API](https://modrinth.com/mod/fabric-api). [Mod Menu](https://modrinth.com/mod/modmenu) is optional for the settings button.
- **NeoForge:** NeoForge 26.3.0.101+.

| Installed on | Behavior |
| --- | --- |
| Both sides | Everything works |
| Client only | Nearby effects work (except block debris); craters stay vanilla |
| Server only | Craters and game rules work; unmodded clients see vanilla explosions |

## Settings

Open via NeoForge's Config button, Mod Menu on Fabric, or `/explosions` (or change settings directly with `/explosions <setting> [value]`, saved to `config/explosions_reimagined.json`).

Tune or toggle smoke, debris, camera shake, flashes, shockwaves, mushroom clouds, scorched ground, and delayed sound—or switch back to vanilla effects. Respects vanilla's **Particles**, **Damage Tilt**, and **Hide Lightning Flashes** options.

### Game rules

Set per world in the settings screen, game rules screen, or with `/gamerule`:

| Game rule | Default | Effect |
| --- | --- | --- |
| `explosions_reimagined:natural_craters` | on | Rounded craters |
| `explosions_reimagined:shatter_glass` | off | Glass in line of sight shatters up to 4× power (TNT: 16 blocks) |
| `explosions_reimagined:strip_leaves` | off | Strips leaves up to 2.5× power |
| `explosions_reimagined:rubble` | off | Launches non-ore blocks as falling blocks instead of item drops |
| `explosions_reimagined:hot_craters` | off | Fresh craters hurt like magma blocks while their embers glow |

## Compatibility

- **Works with:** **Sodium & Iris**, **dedicated servers** (including cross-loader and unmodded clients), **land-claim mods** (craters are calculated before protection runs; rubble and debris only use blocks that aren't protected), and **modded explosions** (ordinary blasts get the effects and can be styled with blast profiles; blasts with custom sounds keep their own).
- **Avoid pairing with:** other explosion visual or crater overhaul mods (they overlap; turn off `explosions_reimagined:natural_craters` if another mod shapes craters).
- **Minor caveats:**
  - **Other shader mods / alternative renderers** (outside Iris) may not render flashes, shockwaves, or water ripples.
  - **Audio / acoustics mods & explosion sound packs:** this mod replaces vanilla explosion audio with its own distance-delayed, wall-muffled sound system while enabled.
  - **Opt-in `rubble` game rule** (off by default): launches real falling blocks, which can land outside the blast area and may interact differently with claim or block-logging mods.

Found a compatibility issue? [Open an issue](https://github.com/Poitchin/ExplosionsReimagined/issues).

## Blast profiles (resource packs & mods)

Effects are defined in `assets/<namespace>/blast_profiles/` (override built-ins in `assets/explosions_reimagined/blast_profiles/`). All fields are optional multipliers of the default blast.

<details>
<summary>Example profile</summary>

```json
{
  "when": { "entity": "somemod:nuke" },
  "fire": { "amount": 1.5, "burn": 1.3, "sprites": "explosions_reimagined:fire_soul", "glow": "#1F4050" },
  "embers": { "amount": 1, "speed": 1.2, "sprite": "explosions_reimagined:ember_soul" },
  "smoke": { "color": "#3A3735", "ground": 0.22, "column": 1, "linger": 1.5 },
  "dust": 1,
  "flash": { "size": 2, "color": "#BFE2FF" },
  "shockwave": { "strength": 1.5, "reach": 1.2, "color": "#F2F7FF" },
  "sound": { "crack": 1, "body": 1, "thump": 1, "rumble": 1.5, "pitch": 0.8, "accent": { "sound": "minecraft:block.bell.use" } },
  "shake": 1.5,
  "water": { "bubbles": 1, "plume": 1.2, "steam": 1, "foam": "#EAF4F7" }
}
```

`when` supports `entity`, `block` (both accept `#tags`), `damage`, `charged`, and `fire`; the most specific match wins. On unmodded servers, only sources that still exist on the client can be matched (e.g. creepers, not crystals or beds).

**For your own mod:** Put profiles in your mod's `assets/<your_mod>/blast_profiles/`. They need no code or dependency, and do nothing when Explosions Reimagined isn't installed.

- **Something that explodes as an entity** (a bomb, a missile): match it with `entity`.
- **A block that explodes:** give the explosion its own damage type and match that, as in `"when": { "damage": "yourmod:reactor" }`. `block` only works for beds and respawn anchors, because Minecraft doesn't pass on which block caused an explosion.
- **Sound:** use Minecraft's normal explosion sound. Explosions with their own sound are left as they are.

</details>

## License

[MIT](LICENSE)
