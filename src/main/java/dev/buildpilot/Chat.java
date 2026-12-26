package dev.buildpilot;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/** Coloured chat lines with clickable buttons, and the action bar. */
final class Chat {
    private Chat() {}

    static void send(String text, ChatFormatting color, MutableComponent... buttons) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        MutableComponent line = Component.literal("[BuildPilot] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text).withStyle(color));
        for (MutableComponent button : buttons) line.append(" ").append(button);
        player.sendSystemMessage(line);
    }

    static void bar(String text, ChatFormatting color) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) player.sendOverlayMessage(Component.literal(text).withStyle(color));
    }

    static MutableComponent start() { return button("Start", "start", ChatFormatting.GREEN, "Start building"); }
    static MutableComponent stop() { return button("Stop", "stop", ChatFormatting.RED, "Stop now"); }
    static MutableComponent status() { return button("Status", "status", ChatFormatting.AQUA, "Show progress"); }
    static MutableComponent menu() { return button("Menu", "gui", ChatFormatting.LIGHT_PURPLE, "Open settings"); }

    private static MutableComponent button(String label, String command, ChatFormatting color, String hint) {
        return Component.literal("[" + label + "]").withStyle(style -> style.withColor(color).withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand("/buildpilot " + command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hint))));
    }
}
