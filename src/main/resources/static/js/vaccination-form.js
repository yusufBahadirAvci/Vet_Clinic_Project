// Live preview of the next due date. The server applies the same rule when a record is added (VaccinationService).
document.querySelectorAll('form[data-vaccination-form]').forEach(form => {
    const vaccine = form.querySelector('[name="vaccineId"]');
    const given = form.querySelector('[name="administeredAt"]');
    const due = form.querySelector('[name="nextDueDate"]');

    function suggestion() {
        const days = Number(vaccine.selectedOptions[0]?.dataset.repeatDays);
        if (!days || !given.value) {
            return '';
        }
        // UTC, so daylight saving changes cannot shift the day
        const date = new Date(given.value + 'T00:00:00Z');
        date.setUTCDate(date.getUTCDate() + days);
        return date.toISOString().slice(0, 10);
    }

    // A date that differs from the suggestion was chosen by the vet; only a new vaccine replaces it.
    let manual = due.value !== suggestion();

    due.addEventListener('input', () => {
        manual = due.value !== suggestion();
    });
    given.addEventListener('change', () => {
        if (!manual) {
            due.value = suggestion();
        }
    });
    vaccine.addEventListener('change', () => {
        due.value = suggestion();
        manual = false;
    });
});
