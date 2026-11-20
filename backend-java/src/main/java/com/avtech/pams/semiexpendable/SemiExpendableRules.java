package com.avtech.pams.semiexpendable;

import com.avtech.pams.common.DocumentNumbers;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * COA Circular 2022-004 on semi-expendable property: a unit costing ₱5,000 or less is low-valued, anything above it (and
 * below the capitalization threshold) high-valued (§4.8). Each class has its own ICS series, SPLV-YYYY-MM-NNNN and
 * SPHV-YYYY-MM-NNNN, one serial per year (§4.14, Annex B II Note 2). Receipts of returns are YYYY-MM-NNN (Annex A.6).
 */
@Component
public class SemiExpendableRules {

    public static final BigDecimal LOW_VALUE_MAX = new BigDecimal("5000");
    public static final String LOW = "low", HIGH = "high";

    /** Every column an ICS number is kept in, so the series never repeats a number. */
    public static final String[] ICS_COLUMNS = {"requests.ics_number", "requests.ics_low_number", "properties.accountability_number",
            "property_transfers.reference_number", "semi_expendable_issues.ics_number"};

    private final DocumentNumbers numbers;

    public SemiExpendableRules(DocumentNumbers numbers) {
        this.numbers = numbers;
    }

    public static String valueClass(BigDecimal unitCost) {
        return unitCost != null && unitCost.compareTo(LOW_VALUE_MAX) <= 0 ? LOW : HIGH;
    }

    public String icsNumber(String valueClass) {
        return numbers.yearSerial(LOW.equals(valueClass) ? "SPLV" : "SPHV", 4, ICS_COLUMNS);
    }

    public String rrspNumber() {
        return numbers.yearSerial(null, 3, "semi_expendable_returns.rrsp_number");
    }
}
