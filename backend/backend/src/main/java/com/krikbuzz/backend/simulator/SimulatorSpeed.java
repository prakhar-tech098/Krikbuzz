package com.krikbuzz.backend.simulator;

public enum SimulatorSpeed {
    NORMAL(1),
    FAST(5),
    TURBO(20);

    private final int factor;

    SimulatorSpeed(int factor) {
        this.factor = factor;
    }

    public int factor() {
        return factor;
    }
}