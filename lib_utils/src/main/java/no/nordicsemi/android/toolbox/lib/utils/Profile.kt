package no.nordicsemi.android.toolbox.lib.utils

enum class Profile {
    QUICK_START,
    BPS,
    CGM,
    CHANNEL_SOUNDING,
    CSC,
    DDFS,
    GLS,
    HRS,
    HTS,
    LBS,
    RSCS,
    PRX,
    BATTERY,
    THROUGHPUT,
    UART,
    MDS,
    DIS,
    DFU;

    override fun toString(): String = when (this) {
        QUICK_START -> "Quick Start"
        BPS -> "Blood Pressure"
        CGM -> "Continuous Glucose"
        CHANNEL_SOUNDING -> "Channel Sounding"
        CSC -> "Cycling Speed and Cadence"
        DDFS -> "Distance Measurement"
        GLS -> "Glucose"
        HRS -> "Heart Rate"
        HTS -> "Health Thermometer"
        LBS -> "LED Button"
        RSCS -> "Running Speed and Cadence"
        PRX -> "Proximity"
        BATTERY -> "Battery"
        THROUGHPUT -> "Throughput"
        UART -> "UART"
        MDS -> "MDS"
        DIS -> "Device Information"
        DFU -> "DFU"
    }
}