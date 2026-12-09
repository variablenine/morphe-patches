package app.variablenine.archive.shift;

/** Lets tests of other packages point the archive client at a server of their own. */
public final class ShiftTesting {

    private static final String REAL = ArcticShift.base;

    private ShiftTesting() {
    }

    public static void pointAt(String base) {
        ArcticShift.base = base;
        ArcticShift.reset();
    }

    public static void restore() {
        ArcticShift.base = REAL;
        ArcticShift.reset();
    }
}
