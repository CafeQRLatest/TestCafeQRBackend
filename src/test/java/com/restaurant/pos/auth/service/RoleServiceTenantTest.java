package com.restaurant.pos.auth.service;

import com.restaurant.pos.auth.domain.RoleEntity;
import com.restaurant.pos.auth.domain.User;
import com.restaurant.pos.auth.repository.MenuRepository;
import com.restaurant.pos.auth.repository.PermissionRepository;
import com.restaurant.pos.auth.repository.RoleRepository;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.common.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Saving a role must never change another tenant's role or the shared ones. */
@ExtendWith(MockitoExtension.class)
class RoleServiceTenantTest {

    @Mock private RoleRepository repository;
    @Mock private PermissionRepository permissionRepository;
    @Mock private MenuRepository menuRepository;
    @Mock private UserRepository userRepository;
    @InjectMocks private RoleService service;

    private final UUID tenant = UUID.randomUUID();
    private final UUID otherTenant = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenant(tenant);
        lenient().when(repository.save(any(RoleEntity.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static RoleEntity role(UUID id, UUID clientId) {
        RoleEntity role = RoleEntity.builder().name("STAFF").build();
        role.setId(id);
        role.setClientId(clientId);
        return role;
    }

    @Test
    void cannotOverwriteAnotherTenantsRole() {
        UUID id = UUID.randomUUID();
        lenient().when(repository.findById(id)).thenReturn(Optional.of(role(id, otherTenant)));

        assertThrows(RuntimeException.class, () -> service.saveRole(role(id, tenant)));
        verify(repository, never()).save(any());
    }

    @Test
    void newRoleAlwaysBelongsToTheCallersTenant() {
        assertEquals(tenant, service.saveRole(role(null, otherTenant)).getClientId());
    }

    @Test
    void editingASharedRoleCopiesItAndMovesOnlyOwnUsers() {
        UUID sharedId = UUID.randomUUID();
        when(repository.findById(sharedId)).thenReturn(Optional.of(role(sharedId, null)));
        User mine = User.builder().roleEntity(role(sharedId, null)).build();
        lenient().when(userRepository.findAllByClientId(tenant)).thenReturn(List.of(mine));

        RoleEntity result = service.saveRole(role(sharedId, null));

        assertNull(result.getId(), "the shared role row must not be reused");
        assertEquals(tenant, result.getClientId());
        assertSame(result, mine.getRoleEntity());
    }
}
