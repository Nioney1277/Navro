package ac.navro.proxy.prediction.environment;


public final class FluidModelUnavailable extends RuntimeException {
    private final LiquidPhysics.Result result;
    public FluidModelUnavailable(LiquidPhysics.Result result) {
        super(result == null || result.unknownReason() == null ? "fluid_model_unknown" : result.unknownReason());
        this.result = result;
    }
    public LiquidPhysics.Result result() { return result; }
}
