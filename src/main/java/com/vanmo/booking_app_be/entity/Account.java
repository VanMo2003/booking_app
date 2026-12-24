package com.vanmo.booking_app_be.entity;

import java.util.Date;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.validator.constraints.Length;

import com.vanmo.booking_app_be.entity.enums.Role;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
@Table(name = "accounts")
public class Account {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    String id;

    @NotNull
    @Column(unique = true)
    @Length(min = 6, message = "Username must be at least 6 characters")
    String username;

    @NotNull
    @Length(min = 6, message = "Password must be at least 6 characters")
    String password;

    @NotNull
    @Enumerated(EnumType.STRING)
    Role role;

    /**
     * Legacy column, always true. It was meant as the admin's lock but nothing ever read it, and every staff account
     * was created with false (Lombok's builder ignored the DTO's default) - so it cannot tell a locked account from a
     * normal one. {@link #locked} is the lock; the API's "status" is its opposite.
     */
    boolean status;

    /** Set by an admin; null (every row from before the column) means not locked. */
    Boolean locked;

    /** When the password last changed; tokens issued before it no longer work. Null = never changed. */
    Date credentialsChangedAt;

    /** Whether a token issued at {@code issuedAt} predates the last password change (JWT times are whole seconds). */
    public boolean issuedBeforeCredentialsChange(Date issuedAt) {
        if (credentialsChangedAt == null || issuedAt == null) {
            return false;
        }
        return issuedAt.getTime() / 1000 < credentialsChangedAt.getTime() / 1000;
    }

    public boolean isLockedOut() {
        return Boolean.TRUE.equals(locked);
    }

    @CreationTimestamp
    @Column(updatable = false)
    Date onCreate;

    @UpdateTimestamp
    Date onUpdate;
}
