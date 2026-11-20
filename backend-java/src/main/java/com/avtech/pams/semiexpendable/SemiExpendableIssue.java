package com.avtech.pams.semiexpendable;

import com.avtech.pams.common.Timestamped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Semi-expendable property handed to someone (COA GAM): expensed when issued, but it stays under that person's
 * accountability (ICS) until returned. Under COA Circular 2022-004 a low-valued line (₱5,000 or less a unit) also ends
 * when its estimated useful life does ("expired": the ICS is cancelled), and every ICS is renewed after three years.
 */
@Entity
@Table(name = "semi_expendable_issues")
public class SemiExpendableIssue extends Timestamped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "request_id")
    private Long requestId;

    @Column(name = "issued_to")
    private Long issuedTo;

    @Column(name = "department_id")
    private Long departmentId;

    @Column(name = "custodian_name")
    private String custodianName;

    @Column(name = "ics_number")
    private String icsNumber;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "quantity_returned", nullable = false)
    private int quantityReturned;

    @Column(name = "issued_date", nullable = false)
    private LocalDate issuedDate;

    @Column(nullable = false)
    private String status = "issued";

    private String remarks;

    @Column(name = "value_class")
    private String valueClass;

    @Column(name = "unit_cost")
    private BigDecimal unitCost;

    @Column(name = "useful_life_years")
    private Integer usefulLifeYears;

    @Column(name = "ics_date")
    private LocalDate icsDate;

    @Column(name = "expires_on")
    private LocalDate expiresOn;

    @Column(name = "renew_by")
    private LocalDate renewBy;

    @Column(name = "previous_ics_number")
    private String previousIcsNumber;

    private String justification;

    protected SemiExpendableIssue() {
    }

    public SemiExpendableIssue(Long itemId, Long requestId, Long issuedTo, Long departmentId, String custodianName,
                               String icsNumber, int quantity, LocalDate issuedDate) {
        this.itemId = itemId;
        this.requestId = requestId;
        this.issuedTo = issuedTo;
        this.departmentId = departmentId;
        this.custodianName = custodianName;
        this.icsNumber = icsNumber;
        this.quantity = quantity;
        this.issuedDate = issuedDate;
    }

    public static final String EXPIRED = "expired";

    /** Value class, cost, useful life and the dates COA Circular 2022-004 sets, recorded at issue. */
    public void classify(String valueClass, BigDecimal unitCost, Integer usefulLifeYears, String justification) {
        this.valueClass = valueClass;
        this.unitCost = unitCost;
        this.usefulLifeYears = usefulLifeYears;
        this.icsDate = issuedDate;
        this.renewBy = issuedDate.plusYears(3);
        this.expiresOn = "low".equals(valueClass) && usefulLifeYears != null ? issuedDate.plusYears(usefulLifeYears) : null;
        this.justification = justification;
    }

    /** Units still under the holder's accountability: none once a low-valued line has lapsed. */
    public int outstanding() {
        return EXPIRED.equals(status) ? 0 : Math.max(0, quantity - quantityReturned);
    }

    /** End of the useful life of a low-valued line: the ICS is cancelled and accountability ends. */
    public void expire() {
        status = EXPIRED;
        renewBy = null;
    }

    /** A new ICS for what is still held, three years on or when the holder changes. */
    public void renew(String newIcsNumber, LocalDate date) {
        previousIcsNumber = icsNumber;
        icsNumber = newIcsNumber;
        icsDate = date;
        renewBy = date.plusYears(3);
    }

    public void recordReturn(int qty, String note) {
        quantityReturned += qty;
        status = quantityReturned >= quantity ? "returned" : "partially_returned";
        if (quantityReturned >= quantity) renewBy = null;
        if (note != null && !note.isBlank()) {
            remarks = remarks == null || remarks.isBlank() ? note.trim() : remarks + " | " + note.trim();
        }
    }

    public Long getId() {
        return id;
    }

    public Long getItemId() {
        return itemId;
    }

    public Long getRequestId() {
        return requestId;
    }

    public Long getIssuedTo() {
        return issuedTo;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public String getCustodianName() {
        return custodianName;
    }

    public String getIcsNumber() {
        return icsNumber;
    }

    public int getQuantity() {
        return quantity;
    }

    public int getQuantityReturned() {
        return quantityReturned;
    }

    public LocalDate getIssuedDate() {
        return issuedDate;
    }

    public String getStatus() {
        return status;
    }

    public String getRemarks() {
        return remarks;
    }

    public String getValueClass() { return valueClass; }
    public BigDecimal getUnitCost() { return unitCost; }
    public Integer getUsefulLifeYears() { return usefulLifeYears; }
    public LocalDate getIcsDate() { return icsDate; }
    public LocalDate getExpiresOn() { return expiresOn; }
    public LocalDate getRenewBy() { return renewBy; }
    public String getPreviousIcsNumber() { return previousIcsNumber; }
    public String getJustification() { return justification; }
}
