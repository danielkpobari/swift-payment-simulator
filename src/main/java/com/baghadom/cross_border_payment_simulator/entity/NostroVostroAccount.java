package com.baghadom.cross_border_payment_simulator.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * One correspondent account: ownerBic's money held at correspondentBic.
 * It is a NOSTRO in the owner's books and a VOSTRO in the correspondent's books;
 * the same row serves both views.
 */
@Entity
@Table(name = "nostro_vostro_account")
@Data
public class NostroVostroAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private String ownerBic;          // bank that owns the funds
    private String correspondentBic;  // bank where the account is held
    private String currency;

    @Column(precision = 19, scale = 2)
    private BigDecimal balance;

    @Column(precision = 19, scale = 2)
    private BigDecimal targetBalance; // treasury tops the account back up to this level

    private String accountType;       // NOSTRO (owner's perspective)
}
