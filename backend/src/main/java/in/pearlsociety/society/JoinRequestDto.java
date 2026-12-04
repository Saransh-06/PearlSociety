package in.pearlsociety.society;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record JoinRequestDto(@NotBlank @Size(max = 40) String flat_unit_number,
                             @Size(max = 1000) String message,
                             Long building_id) {
    public JoinRequestDto(String flat_unit_number, String message) {
        this(flat_unit_number, message, null);
    }
}
