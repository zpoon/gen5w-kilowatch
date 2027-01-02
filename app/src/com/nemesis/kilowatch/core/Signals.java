package com.nemesis.kilowatch.core;

/**
 * Every EV signal and group Kilowatch reads, by the names the car's framework uses
 * (HEVManager$HEVFlag and IHEVService). One place, so the raw page, the log and the
 * decoder all agree. Plug & Charge contract ids (CCM_*PCID*) are never read.
 */
public final class Signals {
    private Signals() {}

    public static final String[] FLAGS = {
        // battery and limits
        "DISPLAY_SOC", "TARGET_SOC_SLOW", "TARGET_SOC_QUICK", "BMS_EVENERGYCAPA",
        // plug and charge state
        "CHARGE_STATE", "CHARGE_STATE_SOC_PC", "CHG_STS", "FAST_CHARGING", "STD_CHA", "STD_CHA_120V",
        "OBC_CHRGINLETTYP", "VCMS_CHRGINLETTYP", "OBC_CHG_FINISHED", "PNC_MODE_STA",
        // stops and alarms
        "VCMS_CHGSTOP_STA", "VCMS_CHGALARM_STA", "VCMS_CHGALARM_SUBCODE", "ALRAM_QUCKCHAR_FAIL",
        // time and power
        "CHARGING_INTEGRATED_REM_TIME", "VCRM_QCHCHRGRMNTIMEVALCUSTOM", "NOT_CHAR_QUICK_REM_TIME_EV",
        "NOT_CHAR_EVSE_REM_TIME_EV", "NOT_CHAR_ICCB_REM_TIME_US", "VCRM_QCKCHRGPWR_CUSTOM",
        "UNIFICATION_CHARGING_CURRENT", "VCMS_CHGINCURRMODSTA",
        // range
        "ELECTRIC_DTE", "DTE_SLOW_CHARGER_SOC", "DTE_QUICK_CHARGER_SOC", "TOTAL_DTE", "TRIP_UNIT",
        // odometer, tenths (the car's EV app divides it by 10), for distance between charges
        "ODOMETER",
        // car on
        "EV_RDY", "VCU_RDY", "VCMS_RDY",
        // utility mode: 2 on, as the car's own system service takes it (SystemService.IsEvUtilityMode)
        "VCU_UTILMODUSMSTA", "VCU_UTILMODWRNMSGSTA",
        // V2L
        "VCMS_V2LMODE", "VCMS_V2L_EST_DISCHG_RMNTIME", "VCU_DTE_V2L_VAL", "CHRG_V2XDISCHRGLIMSOCVAL_SYNC",
        "VCMS_PWRDIS", "OBC_ACPWRDIS",
        // where the energy goes
        "EV_BATTERYCONDITIONING", "XEV_BATHEATPWRMONCON_W", "XEV_BATHEATPWRSUM_WH", "XEV_BATPWRSUM_KWH",
        "MCU_MG1PWRAVNKWVAL", "MCU_MG2PWRAVNKWVAL", "PWR_OTHER_ECU", "HEV_CANDB_GEN",
        // the same on cars of an older data generation (CarKind), as the car's EV app reads them there
        "MOTER_PWR_AVN", "PWR_E_COMPRESSOR",
        "MCU_MG1MOTPOWER_WH", "MCU_MG2MOTPOWER_WH", "MCU_MG1GENPOWER_WH", "MCU_MG2GENPOWER_WH", "DATC_BATTERYPOWSUM_WH",
        "DATC_CLMTPWRCNSMPTN_W", "DATC_CLMTPWRSUM_W", "LDC_LOADPWRSUMVAL", "CF_LDC_12VCHARGE",
        // battery conditioning: the EV service's failure flag and cooling power, then three values
        // from other stock services (BatteryInfo on the car: the body control service's indicator,
        // the cluster's lowest battery temperature and its indicator)
        "BMS_BATTCONDFAILPOPUP", "DATC_BATTERYCOMPPWRCON_W",
        "BCM_BATTCONDINDSTA", "XEV_MIN_BATT_TEMP", "VCU_BATT_COND_IND_STA",
        // the temperature unit (BatteryInfo on the car): the climate service's own setting,
        // 1 °C or 2 °F, and the head unit's region, 1 on a US unit (ro.build.product .USA.)
        "DATC_TEMP_UNIT", "HU_REGION_US",
        // the outside temperature, tenths of a °C (BatteryInfo: the climate service's status)
        "DATC_OUTSIDE_TEMP",
        // the charge port door (ChargePort on the car): Park from the system service (1 = P), and
        // the body control service's charging-door status (type, open/close state, warning; TO CHECK)
        "MICOM_GEAR_P", "BCM_CDM_TYPE", "BCM_CDM_STATE", "BCM_CDM_WARN", "BCM_SBCM_STATE",
        // charging readings the EV service doesn't have (ChargeInfo on the car; read only): the
        // telematics CAN service's charger power (as the car's telematics app reports live charging
        // power: OBC AC power, else CCM mains power, else VCMS EVSE power; x100 of the service's
        // number, unit TO CHECK), battery energy total (x10), charging alarm; and the body control
        // service's charging power derating (0 normal) and power difference flag
        "HS_VCMS_EVSEPWRDIS", "HS_CCM_EVSEMAINSPWR", "HS_OBC_ACPWRDIS", "HS_XEV_BATPWRSUM_KWH",
        "HS_VCMS_CHGALARM_STAT", "HS_VCMS_CHGALARM_SUBCODE", "HS_BMS_SOH", "BCM_VCMS_CHGPWRDERATING", "BCM_CHRG_CHGPWRDIFFFLAG",
        // efficiency
        "AVG_FCI", "TERM_AVG_FCI",
    };

    /** read-only group getters (no arguments) */
    public static final String[] GROUPS = {
        "getLastOBCCurrentInfo", "getLastEconomicChargeTime", "getLastDepartTimeNClimateSet",
        "getRealSchedInfo", "getChargingInfoGen4",
        "getDrivingHistory", "getCO2Rdc",   // energy totals and battery care on older cars (CarKind)
    };

    /**
     * The only setters Kilowatch may call, each reviewed on its own in notes/vehicle-commands.md,
     * and only when the owner has switched "Let Kilowatch change charge settings" on.
     */
    public static final String[] SETTERS = {
        "setTargetSOC", "setVCMSCurrent", "setEconomicChargeTime", "setDepartTimeNClimateSet",
        "setBatteryConditioning",
        // route conditioning (manual preconditioning), only through PrecondControl's Starter
        "setBattCondRouteDis", "setBattCondRemainTime", "setBattCondEvStation",
        // the body control service: open the charge port door, only false (open), only in Park,
        // only through ChargePort (notes/vehicle-commands.md, "Charge port door")
        "requestChargeLockDoor",
        // the level V2L stops at, 20-80 % in tens, and Utility Mode, only 2 (on): CarPower, "V2L limit" and "Utility Mode"
        "setV2XDischrgLimSocVal", "setUtilModeSet",
        // the telematics CAN service: stop an AC charge, start it again: only ChargeSwitch's three requests, only through ChargeNow
        "requestImmediatelyCharging",
    };

    /** true for a name Kilowatch may never read (charging contract ids) */
    public static boolean forbidden(String name) {
        return name == null || name.contains("PCID");
    }
}
