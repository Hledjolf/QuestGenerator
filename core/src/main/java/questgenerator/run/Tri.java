package questgenerator.run;

/** A condition's answer (commanddeck.conditions, "Answers"): TRUE, FALSE or UNKNOWN. */
public enum Tri {
    TRUE, FALSE, UNKNOWN;

    public static Tri of(boolean b) {
        return b ? TRUE : FALSE;
    }

    public Tri not() {
        return this == TRUE ? FALSE : this == FALSE ? TRUE : UNKNOWN;
    }
}
