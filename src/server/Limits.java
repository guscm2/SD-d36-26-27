package server;

/** Parametros configuraveis do servidor: T, LC e LI. */
public class Limits {
    /** Praticamente sem limites. */
    public static final Limits NONE = new Limits(1, Integer.MAX_VALUE, Integer.MAX_VALUE);

    public final int stepCost;           // T
    public final int userLimit;          // LC
    public final int institutionLimit;   // LI

    public Limits(int stepCost, int userLimit, int institutionLimit) {
        if (stepCost < 0 || userLimit < 0 || institutionLimit < 0)
            throw new IllegalArgumentException("limits cannot be negative");
        this.stepCost = stepCost;
        this.userLimit = userLimit;
        this.institutionLimit = institutionLimit;
    }
}