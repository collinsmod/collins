package org.sawiq.collins.mc.ui.kit;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * Keys Collins screens react to, independent of the key codes a version uses (GLFW up to 26.2, SDL scancodes
 * from 26.3). {@link InputConstants} always matches the codes the game's key events carry.
 */
public enum UiKey {
    ENTER, SPACE, BACKSPACE, DELETE, LEFT, RIGHT, UP, DOWN, HOME, END, F, SELECT_ALL, COPY, CUT, PASTE, OTHER;

    /** @param control Ctrl, or Cmd on macOS */
    public static UiKey of(int key, boolean control) {
        if (control) {
            if (key == InputConstants.KEY_A) {
                return SELECT_ALL;
            }
            if (key == InputConstants.KEY_C) {
                return COPY;
            }
            if (key == InputConstants.KEY_X) {
                return CUT;
            }
            if (key == InputConstants.KEY_V) {
                return PASTE;
            }
        }
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
            return ENTER;
        }
        if (key == InputConstants.KEY_SPACE) {
            return SPACE;
        }
        if (key == InputConstants.KEY_BACKSPACE) {
            return BACKSPACE;
        }
        if (key == InputConstants.KEY_DELETE) {
            return DELETE;
        }
        if (key == InputConstants.KEY_LEFT) {
            return LEFT;
        }
        if (key == InputConstants.KEY_RIGHT) {
            return RIGHT;
        }
        if (key == InputConstants.KEY_UP) {
            return UP;
        }
        if (key == InputConstants.KEY_DOWN) {
            return DOWN;
        }
        if (key == InputConstants.KEY_HOME) {
            return HOME;
        }
        if (key == InputConstants.KEY_F) {
            return F;
        }
        return key == InputConstants.KEY_END ? END : OTHER;
    }
}
