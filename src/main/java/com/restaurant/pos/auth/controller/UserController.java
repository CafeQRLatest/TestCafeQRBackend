package com.restaurant.pos.auth.controller;

import com.restaurant.pos.auth.domain.RoleEntity;
import com.restaurant.pos.auth.domain.User;
import com.restaurant.pos.auth.repository.RoleRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
import com.restaurant.pos.client.repository.TerminalRepository;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.common.dto.ApiResponse;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.exception.DuplicateResourceException;
import com.restaurant.pos.common.exception.ResourceNotFoundException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import com.restaurant.pos.auth.domain.Menu;
import com.restaurant.pos.auth.dto.UserProfileDTO;
import org.springframework.security.core.context.SecurityContextHolder;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserRepository repository;
    private final PasswordEncoder passwordEncoder;

    private final RoleRepository roleRepository;
    private final OrganizationRepository organizationRepository;
    private final TerminalRepository terminalRepository;

    public UserController(UserRepository repository, PasswordEncoder passwordEncoder,
            RoleRepository roleRepository, OrganizationRepository organizationRepository,
            TerminalRepository terminalRepository) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.roleRepository = roleRepository;
        this.organizationRepository = organizationRepository;
        this.terminalRepository = terminalRepository;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<List<User>>> getUsers() {
        List<User> users = repository.findAllByClientId(requireTenant());
        return ResponseEntity.ok(ApiResponse.success(users));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<User>> createUser(@RequestBody User user) {
        validateNewUser(user);
        UUID tenant = requireTenant();
        // Never trust identity or ownership from the request body
        user.setId(null);
        user.setClientId(tenant);
        user.setRoleEntity(requireAssignableRole(user.getRoleEntity().getId(), tenant));
        requireOwnBranchAndTerminal(user.getOrgId(), user.getTerminalId(), tenant);
        user.setFirstName(user.getFirstName().trim());
        user.setLastName(user.getLastName().trim());
        user.setEmail(normalizeEmail(user.getEmail()));
        user.setPassword(passwordEncoder.encode(user.getPassword().trim()));
        user.setIsactive("Y");
        if (user.getIsEnabled() == null) {
            user.setIsEnabled(true);
        }
        return ResponseEntity.ok(ApiResponse.success(repository.save(user)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<User>> updateUser(@PathVariable UUID id, @RequestBody User user) {
        UUID tenant = requireTenant();
        User existingUser = repository.findById(java.util.Objects.requireNonNull(id))
                .filter(u -> tenant.equals(u.getClientId()))
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        // Retain existing password unless an explicit new one was provided
        if (user.getPassword() != null && !user.getPassword().trim().isEmpty()) {
            existingUser.setPassword(passwordEncoder.encode(user.getPassword()));
        }

        // Update other fields
        if (!hasText(user.getFirstName())) {
            throw new BusinessException("First name is required.");
        }
        if (!hasText(user.getLastName())) {
            throw new BusinessException("Last name is required.");
        }
        if (!hasText(user.getEmail())) {
            throw new BusinessException("Email is required.");
        }
        if (user.getRoleEntity() == null || user.getRoleEntity().getId() == null) {
            throw new BusinessException("Auth role is required.");
        }
        String normalizedEmail = normalizeEmail(user.getEmail());
        repository.findByEmail(normalizedEmail)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw new DuplicateResourceException("A staff account with this email already exists.");
                });

        RoleEntity role = requireAssignableRole(user.getRoleEntity().getId(), tenant);
        requireOwnBranchAndTerminal(user.getOrgId(), user.getTerminalId(), tenant);

        existingUser.setFirstName(user.getFirstName().trim());
        existingUser.setLastName(user.getLastName().trim());
        existingUser.setEmail(normalizedEmail);
        existingUser.setPhone(user.getPhone());
        existingUser.setRoleEntity(role);
        // Allow orgId to be null/empty for Global Access
        if (user.getOrgId() != null && !user.getOrgId().toString().isEmpty()) {
            existingUser.setOrgId(user.getOrgId());
        } else {
            existingUser.setOrgId(null);
        }

        existingUser.setTerminalId(user.getTerminalId());
        existingUser.setIsactive(user.getIsactive());

        return ResponseEntity.ok(ApiResponse.success(repository.save(existingUser)));
    }

    private void validateNewUser(User user) {
        if (user == null) {
            throw new BusinessException("Staff account details are required.");
        }
        if (!hasText(user.getFirstName())) {
            throw new BusinessException("First name is required.");
        }
        if (!hasText(user.getLastName())) {
            throw new BusinessException("Last name is required.");
        }
        if (!hasText(user.getEmail())) {
            throw new BusinessException("Email is required.");
        }
        if (user.getRoleEntity() == null || user.getRoleEntity().getId() == null) {
            throw new BusinessException("Auth role is required.");
        }
        if (!hasText(user.getPassword())) {
            throw new BusinessException("Password is required for new staff accounts.");
        }
        if (repository.existsByEmail(normalizeEmail(user.getEmail()))) {
            throw new DuplicateResourceException("A staff account with this email already exists.");
        }
    }

    private UUID requireTenant() {
        UUID tenant = TenantContext.getCurrentTenant();
        if (tenant == null) {
            throw new BusinessException("No business is selected for this session.");
        }
        return tenant;
    }

    /** Shared roles (no clientId) and the caller's own roles may be assigned. */
    private RoleEntity requireAssignableRole(UUID roleId, UUID tenant) {
        return roleRepository.findById(roleId)
                .filter(r -> r.getClientId() == null || tenant.equals(r.getClientId()))
                .orElseThrow(() -> new ResourceNotFoundException("Role not found"));
    }

    private void requireOwnBranchAndTerminal(UUID orgId, UUID terminalId, UUID tenant) {
        if (orgId != null && organizationRepository.findByIdAndClientId(orgId, tenant).isEmpty()) {
            throw new ResourceNotFoundException("Branch not found");
        }
        if (terminalId != null && terminalRepository.findByIdAndClientId(terminalId, tenant).isEmpty()) {
            throw new ResourceNotFoundException("Terminal not found");
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }


    @GetMapping("/me")
    public ResponseEntity<ApiResponse<UserProfileDTO>> getMyProfile() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = repository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        
        UserProfileDTO dto = UserProfileDTO.builder()
                .id(user.getId())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .role(user.getRoleEntity() != null ? user.getRoleEntity().getName() : "UNKNOWN")
                .canCancelOrder(user.getRoleEntity() != null ? user.getRoleEntity().getCanCancelOrder() : true)
                .canDeleteOrderItem(user.getRoleEntity() != null ? user.getRoleEntity().getCanDeleteOrderItem() : true)
                .canDecrementOrderItem(user.getRoleEntity() != null ? user.getRoleEntity().getCanDecrementOrderItem() : true)
                .canPrintOrder(user.getRoleEntity() != null && user.getRoleEntity().getCanPrintOrder() != null ? user.getRoleEntity().getCanPrintOrder() : true)
                .canSettlePayment(user.getRoleEntity() == null || !Boolean.FALSE.equals(user.getRoleEntity().getCanSettlePayment()))
                .canOpenCashDrawer(user.getRoleEntity() != null && Boolean.TRUE.equals(user.getRoleEntity().getCanOpenCashDrawer()))
                .canAutoOpenCashDrawer(user.getRoleEntity() == null || !Boolean.FALSE.equals(user.getRoleEntity().getCanAutoOpenCashDrawer()))
                .canViewCashDrawerHistory(user.getRoleEntity() != null && Boolean.TRUE.equals(user.getRoleEntity().getCanViewCashDrawerHistory()))
                .build();

        return ResponseEntity.ok(ApiResponse.success(dto));
    }

    @GetMapping("/menus")
    public ResponseEntity<ApiResponse<List<Menu>>> getMyMenus() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = repository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        
        if (user.getRoleEntity() == null || user.getRoleEntity().getMenus() == null) {
            return ResponseEntity.ok(ApiResponse.success(Collections.emptyList()));
        }
        
        List<Menu> roleMenus = user.getRoleEntity().getMenus().stream()
                .filter(m -> "Y".equalsIgnoreCase(m.getIsactive()))
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success(roleMenus));
    }
}
