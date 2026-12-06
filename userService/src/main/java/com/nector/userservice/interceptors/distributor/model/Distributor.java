package com.nector.userservice.interceptors.distributor.model;

import com.nector.userservice.enums.SalesRole;
import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "distributors")
@Data
public class Distributor {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username", nullable = false, length = 100)
    private String username;

    // WRITE_ONLY: never serialized into API responses
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
    @Column(name = "password", nullable = false, length = 100)
    private String password;
    
    @Column(name = "first_name", nullable = false, length = 50)
    private String firstName;
    
    @Column(name = "last_name", nullable = false, length = 50)
    private String lastName;
    
    @Column(name = "assigned_person", nullable = false, length = 100)
    private String assignedPerson;

    @Column(name = "salesperson_id")
    private Long salespersonId;
    
    @Enumerated(EnumType.STRING)
    @Column(name = "salesperson_role_type")
    private SalesRole salesPersonRoleType;
    
    @Column(name = "distributor_type", nullable = false)
    private String distributorType;
    
    @Column(name = "company_type", nullable = false)
    private String companyType;
    
    @Column(name = "contact_email", nullable = false, unique = true)
    private String contactEmail;

    @Column(name = "phone_number", length = 20)
    private String phoneNumber;

    @Column(name = "alternate_contact", length = 20)
    private String alternateContact;

    @Column(name = "gst_number", length = 20)
    private String gstNumber;
    
    @Column(name = "address", length = 200)
    private String address;
    
    @Column(name = "aadhaar_number", unique = true, length = 12)
    private String aadhaarNumber;
    
    @Column(name = "pan_number", unique = true, length = 10)
    private String panNumber;
    
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DistributorStatus status;
    
    @Column(name = "created_on", nullable = false, updatable = false)
    private LocalDateTime createdOn;
    
    @Column(name = "updated_on")
    private LocalDateTime updatedOn;

    @Column(name = "account_number", length = 100)
    private String accountNumber;

    @Column(name = "account_name",  length = 100)
    private String accountName;

    @Column(name = "ifsc",  length = 100)
    private String ifsc;

    @Column(name = "distributor_code", nullable = false, unique = true, length = 15)
    private String distributorCode;

    @Column(name = "bank_guarantee_number", length = 50)
    private String bankGuaranteeNumber;

    @Column(name = "credit_limit", precision = 15, scale = 2)
    private java.math.BigDecimal creditLimit;

    @Column(name = "credit_balance", precision = 15, scale = 2)
    private java.math.BigDecimal creditBalance;

    @Column(name = "bg_expiry_date")
    private java.time.LocalDate bgExpiryDate;

    @Column(name = "district", length = 100)
    private String district;

    @Column(name = "state", length = 100)
    private String state;

    @Column(name = "state_code", length = 5)
    private String stateCode;

    @Column(name = "pin_code", length = 10)
    private String pinCode;

    @Column(name = "keyperson", length = 100)
    private String keyperson;

    /**
     * The name to show for a distributor: the firm name only, which is stored in firstName.
     * The last name is never added (it is usually empty and printed as "null").
     * Deliberately not a "get..." method, so it is not treated as a stored or JSON property.
     */
    public String displayName() {
        return firstName == null ? "" : firstName.trim();
    }

    /**
     * Older records saved the name as "<firm> null". Used only to show such a saved name; nothing is rewritten.
     */
    public static String withoutNullSuffix(String savedName) {
        return savedName == null ? null : savedName.replaceAll("(\\s+null)+\\s*$", "").trim();
    }

    @PrePersist
    protected void onCreate() {
        createdOn = LocalDateTime.now();
        updatedOn = LocalDateTime.now();
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedOn = LocalDateTime.now();
    }
}
