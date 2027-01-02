package dev.tendrils.ci;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/** Listens on a local port for one command per line, and answers each with one line of JSON. */
public final class ClientDriver {
    /** See mixin/SlowSwitchMixin. */
    public static volatile boolean slowSwitch;
    private static final Deque<String> CHAT = new ArrayDeque<>();
    private static BlockPos mining;
    private static int miningTicks;

    private ClientDriver() {}

    static void start() {
        NeoForge.EVENT_BUS.addListener((ClientChatReceivedEvent e) -> {
            synchronized (CHAT) {
                CHAT.add(e.getMessage().getString());
                if (CHAT.size() > 50) CHAT.remove();
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> mine(Minecraft.getInstance()));
        int port = Integer.getInteger("tendrils.ci.port", 25599);
        Thread t = new Thread(() -> listen(port), "Tendrils CI driver");
        t.setDaemon(true);
        t.start();
    }

    private static void listen(int port) {
        try (ServerSocket server = new ServerSocket(port, 5, InetAddress.getLoopbackAddress())) {
            while (true) {
                try (Socket s = server.accept();
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        PrintStream out = new PrintStream(s.getOutputStream(), true)) {
                    for (String line; (line = in.readLine()) != null; ) {
                        String command = line;
                        String answer;
                        try {
                            answer = Minecraft.getInstance().submit(() -> run(command)).get(60, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            JsonObject o = new JsonObject();
                            o.addProperty("error", e.toString());
                            answer = o.toString();
                        }
                        out.println(answer);
                    }
                } catch (IOException e) {
                    // The script went away. Wait for the next one.
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static String run(String command) {
        Minecraft mc = Minecraft.getInstance();
        String[] words = command.split(" ", 2);
        String rest = words.length > 1 ? words[1] : "";
        switch (words[0]) {
            case "state" -> { }
            case "connect" -> {
                leave(mc);
                ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(rest),
                        new ServerData("ci", rest, ServerData.Type.OTHER), false, null);
            }
            case "leave" -> leave(mc);
            case "say" -> mc.player.connection.sendChat(rest);
            case "fakeproxy" -> PacketDistributor.sendToServer(Driver.fakeProxy(rest.split("\\|", -1)));
            case "command" -> mc.player.connection.sendCommand(rest);
            case "respawn" -> {
                mc.player.respawn();
                mc.setScreen(null);
            }
            case "break" -> mc.gameMode.startDestroyBlock(pos(rest), Direction.UP);
            case "mine" -> {
                String[] p = rest.split(" ", 2);
                miningTicks = Integer.parseInt(p[0]);
                mining = pos(p[1]);
                mc.setScreen(new ChatScreen(""));      // without a screen, the game lets go of the block every tick
            }
            case "use" -> {
                BlockPos pos = pos(rest);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false));
            }
            case "useitem" -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            case "slowswitch" -> slowSwitch = true;
            case "claim" -> PacketDistributor.sendToServer(new Driver.Claim());
            case "quit" -> mc.stop();
            default -> throw new IllegalArgumentException("unknown command " + words[0]);
        }
        return state(mc).toString();
    }

    /** Holds the attack button on a block for some ticks, or until it's gone. */
    private static void mine(Minecraft mc) {
        if (mining == null) return;
        if (mc.level != null && miningTicks-- > 0 && !mc.level.getBlockState(mining).isAir()) {
            mc.gameMode.continueDestroyBlock(mining, Direction.UP);
            return;
        }
        if (mc.level != null) mc.gameMode.stopDestroyBlock();
        mining = null;
        mc.setScreen(null);
    }

    private static void leave(Minecraft mc) {
        if (mc.level != null) mc.level.disconnect();
        mc.disconnect(new TitleScreen());
    }

    private static BlockPos pos(String text) {
        String[] p = text.split(" ");
        return new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
    }

    private static JsonObject state(Minecraft mc) {
        JsonObject o = new JsonObject();
        o.addProperty("screen", mc.screen == null ? null : mc.screen.getClass().getSimpleName());
        o.addProperty("loading", mc.getOverlay() != null);
        if (mc.screen instanceof DisconnectedScreen screen) o.addProperty("disconnected", reason(screen));
        o.addProperty("playing", mc.player != null && mc.level != null);
        if (mc.player != null && mc.level != null) {
            o.addProperty("name", mc.player.getGameProfile().getName());
            o.addProperty("dimension", mc.level.dimension().location().toString());
            o.addProperty("x", mc.player.getX());
            o.addProperty("y", mc.player.getY());
            o.addProperty("z", mc.player.getZ());
            o.addProperty("health", mc.player.getHealth());
            JsonObject items = new JsonObject();
            for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
                ItemStack stack = mc.player.getInventory().getItem(i);
                if (stack.isEmpty()) continue;
                String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                items.addProperty(id, stack.getCount() + (items.has(id) ? items.get(id).getAsInt() : 0));
            }
            o.add("items", items);
            JsonArray tab = new JsonArray();
            mc.player.connection.getListedOnlinePlayers().stream().map(p -> p.getProfile().getName()).sorted().forEach(tab::add);
            o.add("tab", tab);
        }
        JsonArray chat = new JsonArray();
        synchronized (CHAT) {
            CHAT.forEach(chat::add);
            CHAT.clear();
        }
        o.add("chat", chat);
        return o;
    }

    private static String reason(DisconnectedScreen screen) {
        try {
            for (Field f : DisconnectedScreen.class.getDeclaredFields()) {
                if (f.getType() != DisconnectionDetails.class) continue;
                f.setAccessible(true);
                return ((DisconnectionDetails) f.get(screen)).reason().getString();
            }
        } catch (ReflectiveOperationException e) {
            return "unreadable: " + e;
        }
        return "unknown";
    }
}
