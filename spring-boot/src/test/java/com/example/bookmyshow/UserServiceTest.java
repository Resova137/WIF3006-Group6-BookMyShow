package com.example.bookmyshow;

import com.example.bookmyshow.Controllers.UserController;
import com.example.bookmyshow.Dtos.ResponseDtos.UserResponseDto;
import com.example.bookmyshow.Exception.NoUserFoundException;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.Services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for upstream {@link UserService#getOldestUser()} null-age boundary handling.
 */
class UserServiceTest {

    private UserRepository userRepository;
    private UserService userService;
    private UserController userController;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        userService = new UserService();
        ReflectionTestUtils.setField(userService, "userRepository", userRepository);
        userController = new UserController();
        ReflectionTestUtils.setField(userController, "userService", userService);
    }

    @Test
    void getOldestUserIgnoresNullAgesAndReturnsOldestAgedUser() throws Exception {
        User nullAgeAdmin = User.builder().id(1).name("Bootstrap Admin").age(null).email("admin@bms.local").build();
        User younger = User.builder().id(2).name("Elysia").age(21).mobNo("0198765432").email("elysia@um.edu.my").build();
        User nullAgeCustomer = User.builder().id(3).name("Optional Age User").age(null).email("opt@bms.local").build();
        User oldest = User.builder().id(4).name("Niu Bingkun").age(22).mobNo("0123456789").email("bingkun@um.edu.my").build();
        when(userRepository.findAll()).thenReturn(List.of(nullAgeAdmin, younger, nullAgeCustomer, oldest));

        UserResponseDto result = userService.getOldestUser();

        assertThat(result.getName()).isEqualTo("Niu Bingkun");
        assertThat(result.getAge()).isEqualTo(22);
    }

    @Test
    void getOldestUserThrowsNoUserFoundWithoutNpeWhenAllUsersHaveNullAge() {
        User admin = User.builder().id(1).name("Bootstrap Admin").age(null).email("admin@bms.local").build();
        User customer = User.builder().id(2).name("Null Age Customer").age(null).email("cust@bms.local").build();
        when(userRepository.findAll()).thenReturn(List.of(admin, customer));

        assertThatThrownBy(() -> userService.getOldestUser())
                .isInstanceOf(NoUserFoundException.class)
                .hasMessage("No user Found");

        ResponseEntity<UserResponseDto> response = userController.getOldestUser();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatusCode()).isEqualTo("500");
        assertThat(response.getBody().getStatusMessage()).isEqualTo("Failure");
    }

    @Test
    void getOldestUserThrowsNoUserFoundWhenRepositoryIsEmpty() {
        when(userRepository.findAll()).thenReturn(List.of());

        assertThatThrownBy(() -> userService.getOldestUser())
                .isInstanceOf(NoUserFoundException.class)
                .hasMessage("No user Found");
    }
}
