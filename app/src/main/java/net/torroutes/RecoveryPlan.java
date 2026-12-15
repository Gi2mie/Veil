package net.torroutes;

/** A single user-selected connection. Retries never change saved preferences. */
final class RecoveryPlan {
    private static final int[] DELAYS = {3, 8, 20, 45, 90};
    final Rules.BridgeSettings selected;
    final int profile;
    final boolean snowflake;
    private final int failures;

    RecoveryPlan(Rules.BridgeSettings selected) {
        this(selected, selected.active, selected.mode == BridgeProfile.SNOWFLAKE, 0);
    }

    private RecoveryPlan(Rules.BridgeSettings selected, int profile, boolean snowflake, int failures) {
        this.selected = selected;
        this.profile = profile;
        this.snowflake = snowflake;
        this.failures = failures;
    }

    int deadlineSeconds() {
        if (selected.mode == BridgeProfile.AUTO && !snowflake) return 22;
        return snowflake ? 150 : 90;
    }

    int retrySeconds(boolean stalled, boolean stable) {
        if (stalled && (selected.fallback || selected.mode == BridgeProfile.AUTO && !snowflake)) return 0;
        return DELAYS[stable ? 0 : failures];
    }

    RecoveryPlan retry(boolean stable) {
        int next = selected.fallback ? (profile == Rules.PRIMARY_BRIDGES
                ? Rules.BACKUP_BRIDGES : Rules.PRIMARY_BRIDGES) : profile;
        return new RecoveryPlan(selected, next, snowflake || selected.mode == BridgeProfile.AUTO,
                stable ? 1 : Math.min(failures + 1, DELAYS.length - 1));
    }

    boolean unchanged(Rules.BridgeSettings current) {
        return selected.mode == current.mode && selected.active == current.active
                && selected.fallback == current.fallback && selected.primary.equals(current.primary)
                && selected.backup.equals(current.backup);
    }

    Rules.BridgeSettings attempted() {
        return new Rules.BridgeSettings(selected.mode, profile, selected.primary, selected.backup);
    }

    BridgeProfile bridge() {
        if (selected.mode == BridgeProfile.ORBOT) throw new IllegalArgumentException("External client");
        if (selected.mode == BridgeProfile.CUSTOM) {
            return BridgeProfile.custom(attempted().activeBridges(), profile == Rules.BACKUP_BRIDGES);
        }
        return snowflake ? BridgeProfile.snowflake() : BridgeProfile.direct();
    }
}
