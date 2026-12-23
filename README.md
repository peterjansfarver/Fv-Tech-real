# FreakyVille Loot Tracker (1.8.9) — prototype source

This is a **first source prototype**, not a finished/verified release. It contains:
- `ForgeMod/`: a client-side Forge 1.8.9 mod that observes the clientbound `S0DPacketCollectItem` packet and matches it to cached client-visible `EntityItem` data.
- `DesktopApp/`: a Windows Forms companion app that receives local events on `127.0.0.1:28765`, shows a live feed, supports item-ID filters, and clears the feed on a disconnect event.

## Important limits

1. The client can only report pickup events the server sends to this client. Minecraft normally sends pickup animation packets to clients tracking the item/player; this is not a server-wide audit log.
2. The item stack must have been visible to the client and cached before the pickup packet. If the server uses custom item packets, hides entities, or changes pickup behaviour, some events or metadata may be unavailable.
3. Enchantment levels are read from the visible ItemStack NBT (`ench` and `StoredEnchantments`). Custom server enchantments may be represented in lore or custom NBT instead; this prototype does not yet parse every server-specific lore format.
4. This code has **not been compiled or tested against your Lunar installation or FreakyVille**. Treat it as a development starting point, not a working executable.
5. The prototype only processes the host `mc.freakyville.net`. It does not bypass encryption, anti-cheat, authentication, or server visibility rules.

## Build (no tools needed on your PC)

1. Create a GitHub repository and upload the contents of this folder, including `.github`.
2. Open the Actions tab and wait for "Build".
3. Download `mod-jar` and `desktop-app` from the finished run.

## Install

In the Lunar launcher, choose 1.8.9, click the gear next to Launch, and drag the mod JAR into the Forge mods menu.

## Run order

1. Start `FreakyVilleLootTracker.exe` (or run the published app).
2. Start Lunar 1.8.9 with the mod loaded.
3. Join `mc.freakyville.net`.
4. The desktop app should show `Bridge connected` when the mod sends its first event.
5. Use the filter box with comma-separated registry IDs, e.g.
   `minecraft:diamond,minecraft:diamond_chestplate`
   Leave it blank to show all items.
6. The mod sends a `disconnect` event when the Minecraft connection closes; the desktop feed clears.

## Known prototype gaps / next test checklist

- Confirm Lunar custom Forge loading works on your exact launcher build.
- Confirm `NetworkManager.channel()` is exposed in the Lunar Forge runtime.
- Confirm the server sends `S0DPacketCollectItem` and that the item entity's ItemStack metadata is available client-side.
- Confirm FreakyVille custom enchantments are stored in NBT rather than lore-only text.
- Add a dedicated settings file, item picker with icons, export, and a proper installer after the first live test.
