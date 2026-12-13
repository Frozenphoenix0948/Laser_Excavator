package de.balto.laserexcavator.block.excavator;

/** Per-machine target ordering, persisted and synchronized through the menu. */
public enum ExcavatorExcavationPattern {
    RANDOM(0),
    LAYERS(1);

    private final int id;

    ExcavatorExcavationPattern(int id) {
        this.id = id;
    }

    public int id() {
        return id;
    }

    public static ExcavatorExcavationPattern byId(int id) {
        return id == LAYERS.id ? LAYERS : RANDOM;
    }
}
