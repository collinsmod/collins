package org.sawiq.collins.server.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.server.i18n.ServerMessages;
import org.sawiq.collins.server.share.ShareDesk;
import org.sawiq.collins.server.share.ShareIds;
import org.sawiq.collins.server.share.ShareService;

/**
 * {@code /collins share list|approve|decline}: answering share requests from the console or without the mod.
 *
 * @param <S> Brigadier source type of the platform
 */
final class ShareCommands<S> {

    private static final String ID = "id";

    private final Supplier<ShareDesk> desk;
    private final CommandBridge<S> bridge;

    ShareCommands(Supplier<ShareDesk> desk, CommandBridge<S> bridge) {
        this.desk = desk;
        this.bridge = bridge;
    }

    LiteralArgumentBuilder<S> build() {
        return LiteralArgumentBuilder.<S>literal("share")
                .requires(bridge.arguments().requirement(source -> bridge.actor(source).hasPermission(Permission.SHARE_APPROVE)))
                .then(LiteralArgumentBuilder.<S>literal("list").executes(ctx -> list(ctx.getSource())))
                .then(LiteralArgumentBuilder.<S>literal("approve").then(idArg().executes(ctx -> answer(ctx, true))))
                .then(LiteralArgumentBuilder.<S>literal("decline").then(idArg().executes(ctx -> answer(ctx, false))));
    }

    private RequiredArgumentBuilder<S, String> idArg() {
        return RequiredArgumentBuilder.<S, String>argument(ID, bridge.arguments().word())
                .suggests(bridge.arguments().suggestions((ctx, builder) -> {
                    current().ifPresent(d -> d.pendingShares().forEach(request -> builder.suggest(ShareIds.shortId(request.id()))));
                    return builder.buildFuture();
                }));
    }

    private int list(S source) {
        if (!bridge.actor(source).hasPermission(Permission.SHARE_APPROVE)) {
            return reply(source, true, "collins.error.forbidden");
        }
        String locale = bridge.locale(source);
        List<ShareService.ShareRequest> pending = current().map(ShareDesk::pendingShares).orElse(List.of());
        if (pending.isEmpty()) {
            return reply(source, false, "collins.share.list.empty");
        }
        for (ShareService.ShareRequest request : pending) {
            bridge.reply(source, ServerMessages.get(locale, "collins.share.list.entry", ShareIds.shortId(request.id()),
                    request.requesterName(), request.screen().name(), request.media().url()), false);
        }
        return 1;
    }

    private int answer(CommandContext<S> ctx, boolean approve) {
        S source = ctx.getSource();
        if (!bridge.actor(source).hasPermission(Permission.SHARE_APPROVE)) {
            return reply(source, true, "collins.error.forbidden");
        }
        Optional<ShareDesk> current = current();
        Optional<ShareService.ShareRequest> request = current.flatMap(d ->
                ShareIds.find(d.pendingShares(), StringArgumentType.getString(ctx, ID)));
        if (request.isEmpty()) {
            return reply(source, true, "collins.share.unknown");
        }
        String screen = request.get().screen().name();
        return switch (current.get().answerShare(bridge.actor(source), request.get().id(), approve)) {
            case ShareService.Forbidden f -> reply(source, true, "collins.error.forbidden");
            case ShareService.Gone g -> reply(source, true, "collins.share.unknown");
            case ShareService.Declined d -> reply(source, false, "collins.share.done.declined", screen);
            case ShareService.Approved a -> a.outcome().isSuccess()
                    ? reply(source, false, "collins.share.done.approved", screen)
                    : reply(source, true, a.outcome().messageKey());
        };
    }

    private Optional<ShareDesk> current() {
        return Optional.ofNullable(desk.get());
    }

    private int reply(S source, boolean isError, String key, Object... args) {
        bridge.reply(source, ServerMessages.get(bridge.locale(source), key, args), isError);
        return isError ? 0 : 1;
    }
}
