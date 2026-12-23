package net.freakyville.loottracker;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.network.play.server.S0DPacketCollectItem;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;

import java.net.SocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Mod(modid = "fvloottracker", name = "FreakyVille Loot Tracker", version = "0.1.0", clientSideOnly = true)
public class FreakyVilleLootTracker {
    private static final String HANDLER_NAME = "fvloottracker_packet_tap";
    private static final Map<Integer, ItemStack> ITEM_CACHE = new ConcurrentHashMap<Integer, ItemStack>();

    private Channel hookedChannel;
    private boolean wasOnTargetServer = false;
    private World cachedWorld;
    private int ticks;

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        Minecraft mc = Minecraft.getMinecraft();
        boolean target = isTargetServer(mc);

        if (!target && wasOnTargetServer) {
            Bridge.send("{\"type\":\"disconnect\"}");
            ITEM_CACHE.clear();
            hookedChannel = null;
        }
        wasOnTargetServer = target;

        // Entity IDs are reused between worlds.
        if (mc.theWorld != cachedWorld) {
            ITEM_CACHE.clear();
            cachedWorld = mc.theWorld;
        }

        if (!target || mc.getNetHandler() == null) return;

        // Heartbeat, so the desktop app connects even before the first pickup.
        if (hookedChannel != null && ++ticks % 100 == 0) Bridge.send("{\"type\":\"hello\"}");

        // Refresh visible item stacks each tick. Some 1.8.9 servers deliver
        // entity metadata shortly after the initial item-entity spawn.
        if (mc.theWorld != null) {
            for (Object object : mc.theWorld.loadedEntityList) {
                if (object instanceof EntityItem) {
                    EntityItem item = (EntityItem) object;
                    ItemStack stack = visibleStack(item);
                    if (stack != null && stack.getItem() != null) {
                        ITEM_CACHE.put(item.getEntityId(), stack.copy());
                    }
                }
            }
        }

        try {
            Channel channel = mc.getNetHandler().getNetworkManager().channel();
            if (channel != null && channel.isOpen() && channel != hookedChannel) {
                if (channel.pipeline().get(HANDLER_NAME) != null) {
                    channel.pipeline().remove(HANDLER_NAME);
                }
                channel.pipeline().addBefore("packet_handler", HANDLER_NAME, new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                        if (msg instanceof S0DPacketCollectItem) {
                            final S0DPacketCollectItem packet = (S0DPacketCollectItem) msg;
                            Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                                @Override
                                public void run() {
                                    processPickup(packet);
                                }
                            });
                        }
                        super.channelRead(ctx, msg);
                    }
                });
                hookedChannel = channel;
            }
        } catch (Throwable error) {
            // Keep the game alive if Lunar changes its network pipeline.
            if (ticks++ % 200 == 0) System.out.println("[fvloottracker] packet hook failed: " + error);
        }
    }

    @SubscribeEvent
    public void onDisconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (wasOnTargetServer) {
            Bridge.send("{\"type\":\"disconnect\"}");
        }
        wasOnTargetServer = false;
        hookedChannel = null;
        ITEM_CACHE.clear();
    }

    private boolean isTargetServer(Minecraft mc) {
        if (mc.theWorld == null || mc.getNetHandler() == null) return false;
        ServerData data = mc.getCurrentServerData();
        if (data == null || data.serverIP == null) return false;
        String host = data.serverIP.toLowerCase(java.util.Locale.ROOT).trim();
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return "mc.freakyville.net".equals(host);
    }

    private void processPickup(S0DPacketCollectItem packet) {
        Minecraft mc = Minecraft.getMinecraft();
        World world = mc.theWorld;
        if (world == null || !isTargetServer(mc)) return;

        Entity collector = world.getEntityByID(packet.getEntityID());
        if (!(collector instanceof EntityPlayer)) return;

        // Prefer the live entity; fall back to the cache if it is already gone.
        ItemStack stack = null;
        Entity itemEntity = world.getEntityByID(packet.getCollectedItemEntityID());
        if (itemEntity instanceof EntityItem) stack = visibleStack((EntityItem) itemEntity);
        ItemStack cached = ITEM_CACHE.remove(packet.getCollectedItemEntityID());
        if (stack == null) stack = cached;
        if (stack == null || stack.getItem() == null) return;

        String player = ((EntityPlayer) collector).getName();
        ResourceLocation registry = (ResourceLocation) Item.itemRegistry.getNameForObject(stack.getItem());
        String itemId = registry == null ? "unknown" : registry.toString();

        StringBuilder enchantments = new StringBuilder();
        NBTTagList ench = stack.getEnchantmentTagList();
        appendEnchantments(enchantments, ench);
        NBTTagCompound tag = stack.getTagCompound();
        if (tag != null && tag.hasKey("StoredEnchantments", 9)) {
            appendEnchantments(enchantments, tag.getTagList("StoredEnchantments", 10));
        }

        // Custom server enchantments are often only written in the item lore.
        if (tag != null) {
            NBTTagList lore = tag.getCompoundTag("display").getTagList("Lore", 8);
            for (int i = 0; i < lore.tagCount(); i++) {
                String text = lore.getStringTagAt(i).trim();
                if (text.length() == 0) continue;
                if (enchantments.length() > 0) enchantments.append(" | ");
                enchantments.append(text);
            }
        }

        String nbtKey = tag == null ? "" : tag.toString();
        String json = "{"
                + "\"type\":\"pickup\","
                + "\"player\":\"" + Bridge.escape(EnumChatFormatting.getTextWithoutFormattingCodes(player)) + "\","
                + "\"itemId\":\"" + Bridge.escape(itemId) + "\","
                + "\"itemName\":\"" + Bridge.escape(EnumChatFormatting.getTextWithoutFormattingCodes(stack.getDisplayName())) + "\","
                + "\"count\":" + stack.stackSize + ","
                + "\"enchantments\":\"" + Bridge.escape(EnumChatFormatting.getTextWithoutFormattingCodes(enchantments.toString())) + "\","
                + "\"variantKey\":\"" + Bridge.escape(itemId + "|" + stack.getItemDamage() + "|" + nbtKey) + "\""
                + "}";
        Bridge.send(json);
    }

    /** Null until the server has sent the item data (avoids vanilla's "stone" placeholder). */
    private static ItemStack visibleStack(EntityItem entity) {
        ItemStack stack = entity.getDataWatcher().getWatchableObjectItemStack(10);
        return stack == null || stack.getItem() == null ? null : stack.copy();
    }

    private void appendEnchantments(StringBuilder out, NBTTagList list) {
        if (list == null) return;
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound entry = list.getCompoundTagAt(i);
            int id = entry.getShort("id");
            int level = entry.getShort("lvl");
            Enchantment enchantment = Enchantment.getEnchantmentById(id);
            if (enchantment == null) continue;
            if (out.length() > 0) out.append(", ");
            out.append(enchantment.getTranslatedName(level));
        }
    }
}
