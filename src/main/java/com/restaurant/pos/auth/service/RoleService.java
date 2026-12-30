package com.restaurant.pos.auth.service;

import com.restaurant.pos.auth.domain.RoleEntity;
import com.restaurant.pos.auth.domain.Permission;
import com.restaurant.pos.auth.domain.Menu;
import com.restaurant.pos.auth.repository.RoleRepository;
import com.restaurant.pos.auth.repository.PermissionRepository;
import com.restaurant.pos.auth.repository.MenuRepository;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.exception.ResourceNotFoundException;
import com.restaurant.pos.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RoleService {

    private final RoleRepository repository;
    private final PermissionRepository permissionRepository;
    private final MenuRepository menuRepository;
    private final UserRepository userRepository;

    public List<RoleEntity> getMyRoles() {
        UUID currentTenant = TenantContext.getCurrentTenant();
        return repository.findAll().stream()
                .filter(r -> r.getClientId() == null || r.getClientId().equals(currentTenant))
                .collect(Collectors.toMap(
                    RoleEntity::getName,
                    r -> r,
                    (existing, replacement) -> {
                        // Prioritize client-specific role over global role
                        if (replacement.getClientId() != null) {
                            return replacement;
                        }
                        return existing;
                    }
                ))
                .values().stream()
                .collect(Collectors.toList());
    }

    public List<Permission> getAllPermissions() {
        return permissionRepository.findAll();
    }

    public List<Menu> getAllMenus() {
        return menuRepository.findByIsactive("Y");
    }

    @Transactional
    public RoleEntity saveRole(RoleEntity role) {
        UUID tenant = TenantContext.getCurrentTenant();
        if (tenant == null) {
            throw new BusinessException("No business is selected for this session.");
        }
        UUID sharedRoleId = null;
        if (role.getId() != null) {
            RoleEntity existing = repository.findById(role.getId())
                    .filter(r -> r.getClientId() == null || tenant.equals(r.getClientId()))
                    .orElseThrow(() -> new ResourceNotFoundException("Role not found"));
            if (existing.getClientId() == null) {
                if (repository.findByNameAndClientId(role.getName(), tenant).isPresent()) {
                    throw new BusinessException("Your business already has a role named " + role.getName() + ".");
                }
                // Shared roles are used by every tenant: edit a private copy instead
                sharedRoleId = existing.getId();
                role.setId(null);
            }
        }
        role.setClientId(tenant);
        RoleEntity saved = repository.save(role);
        if (sharedRoleId != null) {
            moveOwnUsers(tenant, sharedRoleId, saved);
        }
        return saved;
    }

    /** Managed entities: the new role is flushed with the surrounding transaction. */
    private void moveOwnUsers(UUID tenant, UUID fromRoleId, RoleEntity to) {
        userRepository.findAllByClientId(tenant).stream()
                .filter(u -> u.getRoleEntity() != null && fromRoleId.equals(u.getRoleEntity().getId()))
                .forEach(u -> u.setRoleEntity(to));
    }

    @Transactional
    public void deleteRole(UUID id) {
        repository.deleteById(java.util.Objects.requireNonNull(id));
    }
}
