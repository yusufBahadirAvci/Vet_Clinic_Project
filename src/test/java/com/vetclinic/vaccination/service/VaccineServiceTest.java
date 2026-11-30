package com.vetclinic.vaccination.service;

import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.repository.VaccineRepository;
import com.vetclinic.vaccination.web.VaccineForm;
import com.vetclinic.vaccination.web.VaccineListItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static com.vetclinic.support.TestData.vaccine;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VaccineServiceTest {

    @Mock
    private VaccineRepository vaccineRepository;
    @InjectMocks
    private VaccineService vaccineService;

    @Test
    void listShowsAllForVaccinesWithoutTargetSpecies() {
        Vaccine rabies = vaccine("Rabies", null);
        Vaccine chip = vaccine("Dog Single", Species.DOG);
        chip.setRepeatIntervalDays(null);
        when(vaccineRepository.findAllByOrderByName()).thenReturn(List.of(chip, rabies));

        assertThat(vaccineService.list()).containsExactly(
                new VaccineListItem(null, "Dog Single", "Dog", null, null),
                new VaccineListItem(null, "Rabies", "All", 365, null));
    }

    @Test
    void createTrimsTextAndKeepsBlankIntervalAsSingleDose() {
        when(vaccineRepository.save(any(Vaccine.class))).thenAnswer(inv -> inv.getArgument(0));
        VaccineForm form = form("  Rabies ");
        form.setDescription("   ");

        vaccineService.create(form);

        ArgumentCaptor<Vaccine> saved = ArgumentCaptor.forClass(Vaccine.class);
        verify(vaccineRepository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Rabies");
        assertThat(saved.getValue().getDescription()).isNull();
        assertThat(saved.getValue().getTargetSpecies()).isNull();
        assertThat(saved.getValue().getRepeatIntervalDays()).isNull();
    }

    @Test
    void duplicateNameIsAFieldErrorOnCreate() {
        when(vaccineRepository.existsByNameIgnoreCase("Rabies")).thenReturn(true);

        assertThatThrownBy(() -> vaccineService.create(form(" Rabies")))
                .isInstanceOf(FieldValidationException.class)
                .extracting(e -> ((FieldValidationException) e).getFieldErrors(), MAP)
                .containsEntry("name", VaccineService.NAME_TAKEN);
        verify(vaccineRepository, never()).save(any());
    }

    @Test
    void duplicateNameOnUpdateIgnoresTheVaccineItself() {
        Vaccine rabies = vaccine("Rabies", null);
        when(vaccineRepository.findById(1L)).thenReturn(Optional.of(rabies));
        when(vaccineRepository.existsByNameIgnoreCaseAndIdNot("RABIES", 1L)).thenReturn(false);
        when(vaccineRepository.existsByNameIgnoreCaseAndIdNot("Lyme", 1L)).thenReturn(true);

        vaccineService.update(1L, form("RABIES"));
        assertThat(rabies.getName()).isEqualTo("RABIES");

        assertThatThrownBy(() -> vaccineService.update(1L, form("Lyme")))
                .isInstanceOf(FieldValidationException.class);
        assertThat(rabies.getName()).isEqualTo("RABIES");
    }

    @Test
    void missingVaccineIsNotFound() {
        when(vaccineRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> vaccineService.getForm(99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> vaccineService.update(99L, form("X"))).isInstanceOf(NotFoundException.class);
    }

    private static VaccineForm form(String name) {
        VaccineForm form = new VaccineForm();
        form.setName(name);
        return form;
    }
}
