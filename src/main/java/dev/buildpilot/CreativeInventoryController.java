package dev.buildpilot;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import dev.buildpilot.mixin.CreativeInventoryScreenAccessor;
import dev.buildpilot.mixin.AbstractContainerScreenAccessor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Loads a compact Creative build loadout through the vanilla Creative inventory screen.
 * It does not edit the player inventory directly and does not create or send container packets.
 * All transfers are normal mouse clicks dispatched to CreativeModeInventoryScreen.
 */
final class CreativeInventoryController {
    private static final int SEARCH_RESULT_SLOTS = 45;
    private static final int MAX_LOADOUT_ITEMS = 36;
    private static final int MAX_SCAN_CHECKS_PER_TICK = 280;
    private static final long SCAN_BUDGET_NANOS = 900_000L;
    private static final int RESULT_WAIT_TICKS = 10;

    private enum Phase {
        WAIT_FOR_SCREEN,
        WAIT_FOR_SCAN,
        WAIT_FOR_RESULTS,
        COMPLETE
    }

    private static boolean runActive;
    private static boolean completedThisRun;
    private static boolean preparing;
    private static boolean sawCreativeScreen;
    private static Object runWorld;
    private static Phase phase = Phase.COMPLETE;
    private static long waitUntilTick;
    private static int openWaitTicks;
    private static boolean openKeyRequested;
    private static int itemIndex;
    private static int searchAttempts;
    private static int itemsAdded;
    private static int itemsAlreadyAvailable;
    private static Item currentItem;
    private static EditBox searchBox;
    private static List<Item> loadout = List.of();
    private static SchematicDemandScan demandScan;

    private CreativeInventoryController() {}

    static boolean isPreparing() {
        return preparing;
    }

    static void tick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || !Pilot.isRunning()) {
            resetRun();
            return;
        }
        if (!mc.player.hasInfiniteMaterials() || !Pilot.CONFIG.creativeAutoLoadout) {
            if (runActive) finishWithoutScreen("Creative loadout skipped.");
            return;
        }

        if (!runActive || runWorld != mc.level) beginRun(mc);
        if (completedThisRun || !preparing) return;

        try {
            if (demandScan != null && !demandScan.finished()) demandScan.advance(mc);
            if (demandScan != null && demandScan.finished() && loadout.isEmpty()) {
                loadout = buildLoadout(demandScan.neededItems());
                phase = Phase.WAIT_FOR_SCREEN;
            }

            if (!(mc.gui.screen() instanceof CreativeModeInventoryScreen screen)) {
                if (sawCreativeScreen) {
                    // The player closed the UI before the loadout finished. Respect that choice;
                    // never reopen it or force an inventory action behind the player's back.
                    finishWithoutScreen("Creative inventory preparation cancelled. Building will resume.");
                    return;
                }
                if (mc.gui.screen() == null) {
                    if (!openKeyRequested) {
                        NativeInput.clickInventory(mc);
                        openKeyRequested = true;
                    }
                    openWaitTicks++;
                    Pilot.status = "Opening Creative inventory for build loadout";
                    if (openWaitTicks > 30) {
                        finishWithoutScreen("Could not open Creative inventory. Loadout skipped.");
                    }
                } else {
                    Pilot.status = "Close the current screen to prepare the Creative loadout";
                }
                return;
            }

            sawCreativeScreen = true;
            if (demandScan != null && !demandScan.finished()) {
                Pilot.status = "Scanning nearby schematic blocks for Creative loadout";
                return;
            }
            if (loadout.isEmpty()) loadout = buildLoadout(demandScan == null ? Set.of() : demandScan.neededItems());

            if (searchBox == null) {
                prepareSearchTab(screen);
                Pilot.status = "Preparing Creative item search";
                return;
            }

            long gameTick = mc.level.getGameTime();
            if (gameTick < waitUntilTick) return;

            if (phase == Phase.WAIT_FOR_RESULTS) {
                handleSearchResults(mc, screen, gameTick);
                return;
            }

            processNextItem(mc, screen, gameTick);
        } catch (RuntimeException e) {
            e.printStackTrace();
            finishWithoutScreen("Creative loadout stopped after an inventory error. See the game log.");
        }
    }

    private static void beginRun(Minecraft mc) {
        runActive = true;
        completedThisRun = false;
        preparing = true;
        sawCreativeScreen = false;
        runWorld = mc.level;
        phase = Phase.WAIT_FOR_SCREEN;
        waitUntilTick = 0;
        openWaitTicks = 0;
        openKeyRequested = false;
        itemIndex = 0;
        searchAttempts = 0;
        itemsAdded = 0;
        itemsAlreadyAvailable = 0;
        currentItem = null;
        searchBox = null;
        loadout = List.of();
        demandScan = new SchematicDemandScan(mc);
        Pilot.status = "Preparing Creative inventory loadout";
    }

    private static void resetRun() {
        runActive = false;
        completedThisRun = false;
        preparing = false;
        sawCreativeScreen = false;
        runWorld = null;
        phase = Phase.COMPLETE;
        waitUntilTick = 0;
        openWaitTicks = 0;
        openKeyRequested = false;
        itemIndex = 0;
        searchAttempts = 0;
        itemsAdded = 0;
        itemsAlreadyAvailable = 0;
        currentItem = null;
        searchBox = null;
        loadout = List.of();
        demandScan = null;
    }

    private static void finishWithoutScreen(String message) {
        preparing = false;
        completedThisRun = true;
        phase = Phase.COMPLETE;
        Pilot.status = message;
        Pilot.say(message + " Items added: " + itemsAdded + "; already available: " + itemsAlreadyAvailable + ".");
    }

    private static void finishInScreen() {
        preparing = false;
        completedThisRun = true;
        phase = Phase.COMPLETE;
        Pilot.status = "Creative loadout ready — close inventory to build";
        Pilot.say("Creative loadout ready: added " + itemsAdded + " item type(s); "
                + itemsAlreadyAvailable + " already available. Close the Creative inventory to resume building.");
    }

    private static void prepareSearchTab(CreativeModeInventoryScreen screen) {
        CreativeModeTab searchTab = BuiltInRegistries.CREATIVE_MODE_TAB
                .getValue(CreativeModeTabs.SEARCH.identifier());
        if (searchTab == null) throw new IllegalStateException("Creative search tab is unavailable");

        CreativeInventoryScreenAccessor accessor = (CreativeInventoryScreenAccessor) (Object) screen;
        AbstractContainerScreenAccessor geometry = (AbstractContainerScreenAccessor) (Object) screen;
        // Select the Search tab by sending a normal left-click through the screen, rather than
        // invoking its private tab-selection method or changing the menu programmatically.
        double tabX = geometry.buildPilotGetLeftPos() + accessor.buildPilotGetTabX(searchTab) + 14.0;
        double tabY = geometry.buildPilotGetTopPos() + accessor.buildPilotGetTabY(searchTab) + 14.0;
        click(screen, tabX, tabY);
        searchBox = accessor.buildPilotGetSearchBox();
        if (searchBox == null) throw new IllegalStateException("Creative search field is unavailable");
        searchBox.setValue("");
        searchBox.setFocused(true);
        screen.setFocused(searchBox);
        phase = Phase.WAIT_FOR_SCAN;
    }

    private static void processNextItem(Minecraft mc, CreativeModeInventoryScreen screen, long gameTick) {
        if (itemIndex >= loadout.size() || itemIndex >= MAX_LOADOUT_ITEMS) {
            finishInScreen();
            return;
        }

        Item item = loadout.get(itemIndex);
        int existingIndex = findInventoryIndex(mc, item);
        if (existingIndex >= 0) {
            itemsAlreadyAvailable++;
            if (existingIndex >= 9) {
                int hotbarTarget = findEmptyHotbarIndex(mc);
                if (hotbarTarget >= 0 && moveInventoryItem(screen, mc, existingIndex, hotbarTarget)) {
                    Pilot.status = "Moving " + displayName(item) + " into the hotbar";
                }
            }
            itemIndex++;
            currentItem = null;
            waitUntilTick = gameTick + 1;
            return;
        }

        int destination = findEmptyInventoryIndex(mc);
        if (destination < 0) {
            Pilot.say("Creative loadout stopped: inventory is full. Existing items were not replaced or dropped.");
            finishInScreen();
            return;
        }

        currentItem = item;
        searchAttempts = 0;
        startSearch(screen, item, false);
        waitUntilTick = gameTick + 2;
        phase = Phase.WAIT_FOR_RESULTS;
        Pilot.status = "Searching Creative inventory: " + displayName(item);
    }

    private static void startSearch(CreativeModeInventoryScreen screen, Item item, boolean useIdFallback) {
        String query;
        if (useIdFallback) {
            var id = BuiltInRegistries.ITEM.getKey(item);
            query = id == null ? displayName(item) : id.getPath().replace('_', ' ');
        } else {
            query = displayName(item);
        }
        searchBox.setValue("");
        searchBox.setFocused(true);
        screen.setFocused(searchBox);
        click(screen, searchBox.getX() + searchBox.getWidth() / 2.0,
                searchBox.getY() + searchBox.getHeight() / 2.0);
        query = query.toLowerCase(Locale.ROOT);
        for (int codePoint : query.codePoints().toArray()) {
            screen.charTyped(new CharacterEvent(codePoint));
        }
    }

    private static void handleSearchResults(Minecraft mc, CreativeModeInventoryScreen screen, long gameTick) {
        if (currentItem == null) {
            phase = Phase.WAIT_FOR_SCAN;
            return;
        }
        int resultSlot = findCreativeResult(screen.getMenu(), currentItem);
        if (resultSlot >= 0) {
            int destinationIndex = findEmptyInventoryIndex(mc);
            if (destinationIndex < 0) {
                Pilot.say("Creative loadout stopped: inventory became full. No items were replaced or dropped.");
                finishInScreen();
                return;
            }
            OptionalInt destinationSlot = findInventoryMenuSlot(screen, mc, destinationIndex);
            if (destinationSlot.isEmpty()) {
                skipCurrent("player inventory slot is not visible");
                return;
            }

            clickSlot(screen, resultSlot);
            if (!screen.getMenu().getCarried().isEmpty()) {
                clickSlot(screen, destinationSlot.getAsInt());
            }
            // If the destination click was rejected, put the carried stack back on its source
            // result slot rather than leaving an item attached to the cursor.
            if (!screen.getMenu().getCarried().isEmpty()) clickSlot(screen, resultSlot);

            if (screen.getMenu().getCarried().isEmpty() && findInventoryIndex(mc, currentItem) >= 0) {
                itemsAdded++;
            } else {
                Pilot.say("Could not place " + displayName(currentItem) + " into the inventory; skipped safely.");
            }
            itemIndex++;
            currentItem = null;
            phase = Phase.WAIT_FOR_SCAN;
            waitUntilTick = gameTick + 1;
            return;
        }

        if (gameTick - waitUntilTick >= RESULT_WAIT_TICKS) {
            if (searchAttempts == 0) {
                searchAttempts = 1;
                startSearch(screen, currentItem, true);
                waitUntilTick = gameTick + 2;
            } else {
                skipCurrent("not present in the Creative item catalogue");
            }
        }
    }

    private static void skipCurrent(String reason) {
        if (currentItem != null) {
            System.err.println("[BuildPilot] Creative loadout skipped " + displayName(currentItem) + ": " + reason);
        }
        itemIndex++;
        currentItem = null;
        phase = Phase.WAIT_FOR_SCAN;
        waitUntilTick = 0;
    }

    private static boolean moveInventoryItem(CreativeModeInventoryScreen screen, Minecraft mc,
                                             int sourceIndex, int destinationIndex) {
        OptionalInt source = findInventoryMenuSlot(screen, mc, sourceIndex);
        OptionalInt destination = findInventoryMenuSlot(screen, mc, destinationIndex);
        if (source.isEmpty() || destination.isEmpty() || !screen.getMenu().getCarried().isEmpty()) return false;

        clickSlot(screen, source.getAsInt());
        if (!screen.getMenu().getCarried().isEmpty()) clickSlot(screen, destination.getAsInt());
        if (!screen.getMenu().getCarried().isEmpty()) clickSlot(screen, source.getAsInt());
        return screen.getMenu().getCarried().isEmpty();
    }

    private static int findCreativeResult(CreativeModeInventoryScreen.ItemPickerMenu menu, Item item) {
        // The Creative catalogue occupies the first five rows of nine slots. The remaining
        // slots are the player's own inventory, so do not inspect package-private menu lists.
        for (int i = 0; i < SEARCH_RESULT_SLOTS; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (!stack.isEmpty() && stack.is(item)) return i;
        }
        return -1;
    }

    private static OptionalInt findInventoryMenuSlot(CreativeModeInventoryScreen screen, Minecraft mc,
                                                       int inventoryIndex) {
        // The visible Creative screen is made from 45 catalogue slots followed by the
        // player's 36 inventory slots. Match the underlying inventory and its public slot index
        // instead of touching AbstractContainerMenu's package-private slot collection/lookup.
        AbstractContainerMenu menu = screen.getMenu();
        int firstPlayerSlot = SEARCH_RESULT_SLOTS;
        int endPlayerSlot = firstPlayerSlot + 36;
        for (int menuIndex = firstPlayerSlot; menuIndex < endPlayerSlot; menuIndex++) {
            Slot slot = menu.getSlot(menuIndex);
            if (slot.container == mc.player.getInventory() && slot.getContainerSlot() == inventoryIndex) {
                return OptionalInt.of(menuIndex);
            }
        }
        return OptionalInt.empty();
    }

    private static void clickSlot(CreativeModeInventoryScreen screen, int menuSlot) {
        Slot slot = screen.getMenu().getSlot(menuSlot);
        AbstractContainerScreenAccessor geometry = (AbstractContainerScreenAccessor) (Object) screen;
        double x = geometry.buildPilotGetLeftPos() + slot.x + 8.0;
        double y = geometry.buildPilotGetTopPos() + slot.y + 8.0;
        click(screen, x, y);
    }

    private static void click(CreativeModeInventoryScreen screen, double x, double y) {
        MouseButtonEvent event = new MouseButtonEvent(x, y,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        screen.mouseClicked(event, false);
        screen.mouseReleased(event);
    }

    private static int findInventoryIndex(Minecraft mc, Item item) {
        List<ItemStack> inventory = mc.player.getInventory().getNonEquipmentItems();
        for (int i = 0; i < inventory.size() && i < 36; i++) {
            if (inventory.get(i).is(item)) return i;
        }
        return -1;
    }

    private static int findEmptyHotbarIndex(Minecraft mc) {
        List<ItemStack> inventory = mc.player.getInventory().getNonEquipmentItems();
        for (int i = 0; i < Math.min(9, inventory.size()); i++) {
            if (inventory.get(i).isEmpty()) return i;
        }
        return -1;
    }

    private static int findEmptyInventoryIndex(Minecraft mc) {
        List<ItemStack> inventory = mc.player.getInventory().getNonEquipmentItems();
        for (int i = 0; i < Math.min(9, inventory.size()); i++) {
            if (inventory.get(i).isEmpty()) return i;
        }
        for (int i = 9; i < Math.min(36, inventory.size()); i++) {
            if (inventory.get(i).isEmpty()) return i;
        }
        return -1;
    }

    private static String displayName(Item item) {
        return new ItemStack(item).getHoverName().getString();
    }

    private static List<Item> buildLoadout(Set<Item> schematicItems) {
        LinkedHashSet<Item> items = new LinkedHashSet<>();
        // Tools and common building utilities are prioritized so they occupy the first free
        // hotbar slots. Schematic-specific block types follow and fill the remaining inventory.
        items.add(Items.NETHERITE_PICKAXE);
        items.add(Items.NETHERITE_AXE);
        items.add(Items.NETHERITE_SHOVEL);
        items.add(Items.NETHERITE_HOE);
        items.add(Items.NETHERITE_SWORD);
        items.add(Items.SHEARS);
        items.add(Items.TORCH);
        items.add(Items.WATER_BUCKET);
        items.add(Items.SCAFFOLDING);
        items.add(Items.COBBLESTONE);
        if (schematicItems != null) {
            for (Item item : schematicItems) {
                if (item != null && item != Items.AIR) items.add(item);
            }
        }
        List<Item> result = new ArrayList<>(Math.min(items.size(), MAX_LOADOUT_ITEMS));
        for (Item item : items) {
            if (result.size() >= MAX_LOADOUT_ITEMS) break;
            result.add(item);
        }
        return result;
    }

    /** Incremental player-centred scan of missing schematic block types. */
    private static final class SchematicDemandScan {
        private record Volume(int id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}
        private record Cell(int id, int x, int y, int z) {}

        private final List<Volume> volumes = new ArrayList<>();
        private final LinkedHashSet<Item> needed = new LinkedHashSet<>();
        private int volumeIndex;
        private int x, y, z;
        private boolean cursorReady;
        private boolean finished;

        SchematicDemandScan(Minecraft mc) {
            try {
                BlockPos center = mc.player.blockPosition();
                String dimension = mc.level.dimension().identifier().toString();
                for (int id : BuildPrint.ids()) {
                    if (!BuildPrint.visible(id) || !dimension.equals(BuildPrint.dimension(id))) continue;
                    int[] bounds = BuildPrint.bounds(id);
                    if (bounds == null || bounds.length < 6) continue;
                    int minX = Math.max(bounds[0], center.getX() - 20);
                    int maxX = Math.min(bounds[3], center.getX() + 20);
                    int minY = Math.max(bounds[1], center.getY() - 8);
                    int maxY = Math.min(bounds[4], center.getY() + 8);
                    int minZ = Math.max(bounds[2], center.getZ() - 20);
                    int maxZ = Math.min(bounds[5], center.getZ() + 20);
                    if (minX <= maxX && minY <= maxY && minZ <= maxZ) {
                        volumes.add(new Volume(id, minX, minY, minZ, maxX, maxY, maxZ));
                    }
                }
                if (volumes.isEmpty()) finished = true;
            } catch (RuntimeException e) {
                finished = true;
                System.err.println("[BuildPilot] Creative schematic demand scan unavailable: " + e);
            }
        }

        void advance(Minecraft mc) {
            long started = System.nanoTime();
            int checked = 0;
            try {
                while (checked < MAX_SCAN_CHECKS_PER_TICK
                        && System.nanoTime() - started < SCAN_BUDGET_NANOS) {
                    Cell cell = nextCell();
                    if (cell == null) {
                        finished = true;
                        return;
                    }
                    checked++;
                    if ("MISSING".equals(BuildPrint.status(cell.id(), cell.x(), cell.y(), cell.z()))) {
                        Item item = Pilot.itemFor(BuildPrint.expected(cell.id(), cell.x(), cell.y(), cell.z()));
                        if (item != Items.AIR) needed.add(item);
                    }
                }
            } catch (RuntimeException e) {
                finished = true;
                System.err.println("[BuildPilot] Creative schematic demand scan stopped: " + e);
            }
        }

        private Cell nextCell() {
            while (volumeIndex < volumes.size()) {
                Volume volume = volumes.get(volumeIndex);
                if (!cursorReady) {
                    x = volume.minX();
                    y = volume.minY();
                    z = volume.minZ();
                    cursorReady = true;
                }
                Cell result = new Cell(volume.id(), x, y, z);
                if (z < volume.maxZ()) z++;
                else if (y < volume.maxY()) { y++; z = volume.minZ(); }
                else if (x < volume.maxX()) { x++; y = volume.minY(); z = volume.minZ(); }
                else { volumeIndex++; cursorReady = false; }
                return result;
            }
            return null;
        }

        boolean finished() { return finished; }
        Set<Item> neededItems() { return needed; }
    }
}
