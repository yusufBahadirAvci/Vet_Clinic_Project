package com.vetclinic.vaccination.service;

/**
 * Counts the reminders that one job run claimed itself. The listener handles the events on the thread that runs the
 * job, so a per-thread counter belongs to exactly one run: two overlapping runs (on two threads) never share it.
 * This keeps {@code VaccineDueEvent} unchanged and the job free of any sending logic.
 */
public final class ReminderRunTally {

    private static final ThreadLocal<int[]> CURRENT = new ThreadLocal<>();

    private ReminderRunTally() {
    }

    /** Called by the job before it publishes its events. */
    static void begin() {
        CURRENT.set(new int[1]);
    }

    /** Called by the job when it is done; returns the count of this run. */
    static int end() {
        int[] counter = CURRENT.get();
        CURRENT.remove();
        return counter == null ? 0 : counter[0];
    }

    /** The listener won the claim of a reminder and queued its message. */
    public static void recordQueued() {
        int[] counter = CURRENT.get();
        if (counter != null) {
            counter[0]++;
        }
    }

    /** The listener gave a queued reminder back (the message could not be queued). */
    public static void recordUndone() {
        int[] counter = CURRENT.get();
        if (counter != null && counter[0] > 0) {
            counter[0]--;
        }
    }
}
