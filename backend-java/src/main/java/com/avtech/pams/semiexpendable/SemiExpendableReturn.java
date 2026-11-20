package com.avtech.pams.semiexpendable;

import com.avtech.pams.common.Timestamped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;

/**
 * A Receipt of Returned Semi-Expendable Property (COA Circular 2022-004, Annex A.6): what an end-user handed back, from a
 * request-issued ICS line or a tagged asset, serviceable or not. Unserviceable returns are listed on the IIRUSP for disposal.
 */
@Entity
@Table(name = "semi_expendable_returns")
public class SemiExpendableReturn extends Timestamped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rrsp_number", nullable = false)
    private String rrspNumber;

    @Column(name = "return_date", nullable = false)
    private LocalDate returnDate;

    @Column(name = "issue_id")
    private Long issueId;

    @Column(name = "property_id")
    private Long propertyId;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private boolean serviceable;

    @Column(name = "ics_number")
    private String icsNumber;

    @Column(name = "end_user")
    private String endUser;

    private String remarks;

    @Column(name = "received_by")
    private Long receivedBy;

    protected SemiExpendableReturn() {
    }

    public SemiExpendableReturn(String rrspNumber, LocalDate returnDate, Long issueId, Long propertyId, Long itemId, int quantity,
                                boolean serviceable, String icsNumber, String endUser, String remarks, Long receivedBy) {
        this.rrspNumber = rrspNumber;
        this.returnDate = returnDate;
        this.issueId = issueId;
        this.propertyId = propertyId;
        this.itemId = itemId;
        this.quantity = quantity;
        this.serviceable = serviceable;
        this.icsNumber = icsNumber;
        this.endUser = endUser;
        this.remarks = remarks;
        this.receivedBy = receivedBy;
    }

    public Long getId() { return id; }
    public String getRrspNumber() { return rrspNumber; }
    public LocalDate getReturnDate() { return returnDate; }
    public Long getIssueId() { return issueId; }
    public Long getPropertyId() { return propertyId; }
    public Long getItemId() { return itemId; }
    public int getQuantity() { return quantity; }
    public boolean isServiceable() { return serviceable; }
    public String getIcsNumber() { return icsNumber; }
    public String getEndUser() { return endUser; }
    public String getRemarks() { return remarks; }
    public Long getReceivedBy() { return receivedBy; }
}
