package org.sawiq.collins.domain.access;

/** Permission nodes checked by the server. Platforms map them to their own permission systems. */
public enum Permission {
    SCREEN_CREATE("collins.screen.create", true),
    SCREEN_DELETE("collins.screen.delete", true),
    SCREEN_EDIT("collins.screen.edit", true),
    SCREEN_CONTROL("collins.screen.control", true),
    SCREEN_MODE_BROADCAST("collins.screen.mode.broadcast", true),
    SHARE_REQUEST("collins.share.request", false),
    SHARE_APPROVE("collins.share.approve", true),
    PLAYLIST_MANAGE("collins.playlist.manage", true),
    ADMIN_BYPASS("collins.admin.bypass", true),
    ADMIN_MENU("collins.admin.menu", true),
    ADMIN_RELOAD("collins.admin.reload", true);

    private final String node;
    private final boolean operatorOnlyByDefault;

    Permission(String node, boolean operatorOnlyByDefault) {
        this.node = node;
        this.operatorOnlyByDefault = operatorOnlyByDefault;
    }

    public String node() {
        return node;
    }

    /** Default when no permission plugin answers: true means only operators have it. */
    public boolean isOperatorOnlyByDefault() {
        return operatorOnlyByDefault;
    }
}
