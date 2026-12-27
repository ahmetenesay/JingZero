package net.chiretallyn.jing_zero.profiler;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.function.Consumer;

/**
 * In-game Brigadier command controller for JingZero profiling captures:
 * <ul>
 *   <li>{@code /jz profiler vtune start} / {@code /jz profiler vtune stop}</li>
 *   <li>{@code /jz profiler advisor start} / {@code /jz profiler advisor stop}</li>
 *   <li>{@code /jz profiler nvtx start} / {@code /jz profiler nvtx stop}</li>
 *   <li>{@code /jz profiler status}</li>
 * </ul>
 * Registered on the Forge client command bus (works in singleplayer even without cheats enabled,
 * sharing the integrated server's JVM PID) and on the dedicated server command bus when running headless.
 */
public final class JzProfilerCommand {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler-Cmd");

    private JzProfilerCommand() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        register(event.getDispatcher(), true);
    }

    @SubscribeEvent
    public static void onRegisterServerCommands(RegisterCommandsEvent event) {
        // Avoid duplicating /jz in singleplayer where client command dispatcher already handles it.
        if (FMLEnvironment.dist.isDedicatedServer()) {
            register(event.getDispatcher(), false);
        }
    }

    /**
     * Registers the {@code /jz} command tree onto any Brigadier {@link CommandDispatcher}.
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, boolean clientSide) {
        LiteralArgumentBuilder<CommandSourceStack> profilerNode = Commands.literal("profiler")
                .then(buildToolNode(ProfilerTool.VTUNE, clientSide))
                .then(buildToolNode(ProfilerTool.ADVISOR, clientSide))
                .then(buildToolNode(ProfilerTool.NVTX, clientSide))
                .then(Commands.literal("status").executes(ctx -> {
                    Consumer<String> sink = createFeedbackSink(ctx.getSource(), clientSide);
                    sink.accept(JzProfilerManager.getInstance().getStatusSummary());
                    return 1;
                }));

        profilerNode.executes(ctx -> {
            Consumer<String> sink = createFeedbackSink(ctx.getSource(), clientSide);
            sink.accept(JzProfilerManager.getInstance().getStatusSummary());
            return 1;
        });

        dispatcher.register(Commands.literal("jz")
                .executes(ctx -> {
                    Consumer<String> sink = createFeedbackSink(ctx.getSource(), clientSide);
                    sink.accept(JzProfilerManager.getInstance().getStatusSummary());
                    return 1;
                })
                .then(profilerNode));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildToolNode(ProfilerTool tool, boolean clientSide) {
        return Commands.literal(tool.cliName())
                .then(Commands.literal("start").executes(ctx -> {
                    Consumer<String> sink = createFeedbackSink(ctx.getSource(), clientSide);
                    boolean ok = JzProfilerManager.getInstance().startSession(tool, sink);
                    return ok ? 1 : 0;
                }))
                .then(Commands.literal("stop").executes(ctx -> {
                    Consumer<String> sink = createFeedbackSink(ctx.getSource(), clientSide);
                    boolean ok = JzProfilerManager.getInstance().stopSession(tool, sink);
                    return ok ? 1 : 0;
                }));
    }

    private static Consumer<String> createFeedbackSink(CommandSourceStack source, boolean clientSide) {
        return msg -> {
            String plain = JzProfilerCliFormatter.stripFormatting(msg);
            for (String line : plain.split("\\R")) {
                if (!line.isEmpty()) {
                    LOGGER.info("{}", line);
                }
            }
            String[] coloredLines = (msg != null ? msg : "").split("\\R");
            if (clientSide) {
                try {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null) {
                        mc.execute(() -> {
                            try {
                                if (mc.player != null) {
                                    for (String line : coloredLines) {
                                        mc.player.displayClientMessage(JzProfilerCliFormatter.toComponent(line), false);
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        });
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (source != null) {
                try {
                    for (String line : coloredLines) {
                        final Component comp = JzProfilerCliFormatter.toComponent(line);
                        source.sendSuccess(() -> comp, false);
                    }
                } catch (Throwable ignored) {
                }
            }
        };
    }
}
