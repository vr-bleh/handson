package dev.lumaria.handson;

import java.util.function.Consumer;

/** Hooks the client fills in, so common code can open a screen without knowing about the client. */
public final class Menus {
    private Menus() {}

    /** Open the menu of an object (client only). */
    public static Consumer<PlacedItem> open = object -> {};
}
