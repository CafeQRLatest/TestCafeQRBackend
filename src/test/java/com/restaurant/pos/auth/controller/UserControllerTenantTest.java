package com.restaurant.pos.auth.controller;

import com.restaurant.pos.auth.domain.RoleEntity;
import com.restaurant.pos.auth.domain.User;
import com.restaurant.pos.auth.repository.RoleRepository;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
import com.restaurant.pos.client.repository.TerminalRepository;
import com.restaurant.pos.common.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** A tenant admin must only ever read, create or change users of their own tenant. */
@ExtendWith(MockitoExtension.class)
class UserControllerTenantTest {

    @Mock private UserRepository repository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private RoleRepository roleRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private TerminalRepository terminalRepository;
    @InjectMocks private UserController controller;

    private final UUID tenant = UUID.randomUUID();
    private final UUID otherTenant = UUID.randomUUID();
    private final RoleEntity ownRole = role(tenant);

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenant(tenant);
        lenient().when(roleRepository.findById(ownRole.getId())).thenReturn(Optional.of(ownRole));
        lenient().when(repository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static RoleEntity role(UUID clientId) {
        RoleEntity role = RoleEntity.builder().name("ADMIN").build();
        role.setId(UUID.randomUUID());
        role.setClientId(clientId);
        return role;
    }

    private User user(UUID clientId) {
        User user = User.builder().firstName("A").lastName("B").email("a@example.test")
                .password("new-password").roleEntity(ownRole).build();
        user.setClientId(clientId);
        return user;
    }

    private User saved() {
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void cannotUpdateAnotherTenantsUser() {
        User victim = user(otherTenant);
        victim.setId(UUID.randomUUID());
        lenient().when(repository.findById(victim.getId())).thenReturn(Optional.of(victim));

        assertThrows(RuntimeException.class, () -> controller.updateUser(victim.getId(), user(tenant)));
        verify(repository, never()).save(any());
    }

    @Test
    void listsOnlyOwnTenantUsers() {
        User mine = user(tenant);
        lenient().when(repository.findAll()).thenReturn(List.of(mine, user(otherTenant), user(null)));
        lenient().when(repository.findAllByClientId(tenant)).thenReturn(List.of(mine));

        assertEquals(List.of(mine), controller.getUsers().getBody().getData());
    }

    @Test
    void createIgnoresClientIdAndIdFromTheRequest() {
        User request = user(otherTenant);
        request.setId(UUID.randomUUID());

        controller.createUser(request);

        assertEquals(tenant, saved().getClientId());
        assertNull(saved().getId());
    }

    @Test
    void cannotAssignAnotherTenantsRole() {
        RoleEntity foreign = role(otherTenant);
        lenient().when(roleRepository.findById(foreign.getId())).thenReturn(Optional.of(foreign));
        User request = user(null);
        request.setRoleEntity(foreign);

        assertThrows(RuntimeException.class, () -> controller.createUser(request));
        verify(repository, never()).save(any());
    }

    @Test
    void cannotAssignAnotherTenantsBranch() {
        User request = user(null);
        request.setOrgId(UUID.randomUUID());

        assertThrows(RuntimeException.class, () -> controller.createUser(request));
        verify(repository, never()).save(any());
    }

    @Test
    void cannotAssignAnotherTenantsTerminal() {
        User request = user(null);
        request.setTerminalId(UUID.randomUUID());

        assertThrows(RuntimeException.class, () -> controller.createUser(request));
        verify(repository, never()).save(any());
    }
}
