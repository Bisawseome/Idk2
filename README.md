# Build Resizer (Fabric, Minecraft 26.3)

## Build
Needs JDK 25 and internet access on the first run.

    ./gradlew build        (Windows: gradlew.bat build)

The mod is build/libs/resizer-1.0.0.jar. Put it in `mods/` with Fabric API.
On a server, install it on the server and on every client.

## Use (Creative mode). /give @s resizer:wand
- Wand: left click corner 1, right click corner 2, sneak + right click to copy, right click to place.
- Wand, sneak + left click: delete a whole resized build.
- Without the wand, on a resized build: break one mini block, right click holding a block to add one,
  or right click a door, trapdoor, gate or lever to toggle it.
- [ ] size, R rotate, Z undo, M menu (open chat to click the buttons).
- /resizer scale N, stretch X Y Z, me N (your size), save NAME, load NAME, mirror.

## Live builds: /give @s resizer:live_wand
Select, copy and place like the normal wand. Buttons, levers and redstone run in a
full-size copy far away (x/z 20,000,000) and the resized build mirrors it.
Max 4096 positions. Include empty space in the selection if parts need to move into it.
Chests, furnaces, crafting tables and other menus open. Containers start empty,
and deleting a live build loses what is inside. Crops don't grow on their own.
Items, TNT, minecarts and mobs don't appear. Signs, beds and banners don't display.

## Shrink rays: /give @s resizer:shrink_ray  and  resizer:ray_gun
The block fires where you were looking when you placed it. Right click: on/off.
Sneak + right click: shrink/grow. Redstone powers it. The gun fires while you hold
right click (sneak to grow). Creatures go from x0.0625 to x8. Single blocks shrink,
and the grow beam restores them. Items, boats and minecarts are not affected.

## Limits
- Chests, signs, beds and fluids don't display or work. Buttons and redstone don't work.
- 1x places real blocks. Max 20,000 copied blocks. Ghost preview up to 300 visible blocks.
