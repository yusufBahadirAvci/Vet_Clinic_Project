package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.ApplicationStatus;

import java.time.LocalDateTime;

/** An application as shown to the vet. {@code toString} leaves the applicant out (CLAUDE.md rule 10). */
public record ApplicationItem(Long id, String name, String email, String phone, String message,
                              ApplicationStatus status, String statusLabel, LocalDateTime appliedAt) {

    @Override
    public String toString() {
        return "ApplicationItem[id=" + id + ", status=" + status + "]";
    }
}
