package com.restaurant.pos.hardwareorder.service;

import com.restaurant.pos.auth.domain.RoleEntity;
import com.restaurant.pos.auth.domain.User;
import com.restaurant.pos.auth.repository.RoleRepository;
import com.restaurant.pos.auth.repository.UserRepository;
import com.restaurant.pos.auth.service.AuthService;
import com.restaurant.pos.auth.service.EmailService;
import com.restaurant.pos.client.domain.Client;
import com.restaurant.pos.client.domain.Organization;
import com.restaurant.pos.client.repository.ClientRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
import com.restaurant.pos.hardwareorder.domain.HardwareOrder;
import com.restaurant.pos.hardwareorder.dto.CreateHardwareOrderRequest;
import com.restaurant.pos.hardwareorder.dto.CustomerDetailsDto;
import com.restaurant.pos.hardwareorder.dto.VerifyHardwareOrderRequest;
import com.restaurant.pos.hardwareorder.repository.HardwareOrderRepository;
import com.restaurant.pos.payment.dto.RazorpayOrderResponse;
import com.restaurant.pos.payment.service.MetaCapiService;
import com.restaurant.pos.payment.service.RazorpayService;
import com.restaurant.pos.product.service.DefaultUomService;
import com.restaurant.pos.purchasing.service.DefaultCurrencyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HardwareOrderServiceTest {

    private HardwareOrderRepository hardwareOrderRepository;
    private RazorpayService razorpayService;
    private EmailService emailService;
    private UserRepository userRepository;
    private ClientRepository clientRepository;
    private OrganizationRepository organizationRepository;
    private RoleRepository roleRepository;
    private AuthService authService;
    private DefaultUomService defaultUomService;
    private DefaultCurrencyService defaultCurrencyService;
    private PasswordEncoder passwordEncoder;
    private MetaCapiService metaCapiService;
    private HardwareOrderService service;

    @BeforeEach
    void setUp() {
        hardwareOrderRepository = mock(HardwareOrderRepository.class);
        razorpayService = mock(RazorpayService.class);
        emailService = mock(EmailService.class);
        userRepository = mock(UserRepository.class);
        clientRepository = mock(ClientRepository.class);
        organizationRepository = mock(OrganizationRepository.class);
        roleRepository = mock(RoleRepository.class);
        authService = mock(AuthService.class);
        defaultUomService = mock(DefaultUomService.class);
        defaultCurrencyService = mock(DefaultCurrencyService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        metaCapiService = mock(MetaCapiService.class);

        when(passwordEncoder.encode(anyString())).thenReturn("encoded-pw");
        when(hardwareOrderRepository.save(any(HardwareOrder.class))).thenAnswer(inv -> inv.getArgument(0));

        service = new HardwareOrderService(
                hardwareOrderRepository,
                razorpayService,
                emailService,
                userRepository,
                clientRepository,
                organizationRepository,
                roleRepository,
                authService,
                defaultUomService,
                defaultCurrencyService,
                passwordEncoder,
                metaCapiService
        );
    }

    @Test
    void createPayment_maldivesCustomerUsesUsdAndE164Phone() {
        when(razorpayService.createOrder(eq(3200L), eq("USD"), anyString(), anyMap()))
                .thenReturn(RazorpayOrderResponse.builder()
                        .orderId("order_mv_1")
                        .amount(3200L)
                        .currency("USD")
                        .keyId("rzp_test_123")
                        .build());

        CreateHardwareOrderRequest req = CreateHardwareOrderRequest.builder()
                .planId("SOFTWARE_ONLY")
                .currency("USD")
                .customer(CustomerDetailsDto.builder()
                        .name("Ahmed Waheed")
                        .businessName("Canvas Cafe")
                        .posType("CAFE")
                        .phone("733-2764")
                        .email("CanvasCafe2@gmail.com")
                        .country("MV")
                        .dialCode("+960")
                        .timezone("Indian/Maldives")
                        .build())
                .build();

        Map<String, Object> res = service.createPayment(req);

        assertThat(res.get("orderId")).isEqualTo("order_mv_1");
        assertThat(res.get("amount")).isEqualTo(3200L);
        assertThat(res.get("currency")).isEqualTo("USD");

        ArgumentCaptor<HardwareOrder> orderCaptor = ArgumentCaptor.forClass(HardwareOrder.class);
        verify(hardwareOrderRepository).save(orderCaptor.capture());
        HardwareOrder saved = orderCaptor.getValue();
        assertThat(saved.getCustomerPhone()).isEqualTo("+9607332764");
        assertThat(saved.getCountry()).isEqualTo("MV");
        assertThat(saved.getTimezone()).isEqualTo("Indian/Maldives");
        assertThat(saved.getLocalCurrencyCode()).isEqualTo("MVR");
        assertThat(saved.getBusinessName()).isEqualTo("Canvas Cafe");
    }

    @Test
    void createPayment_indiaPhoneStartingWith91AndEnforcesInr() {
        when(razorpayService.createOrder(eq(499900L), eq("INR"), anyString(), anyMap()))
                .thenReturn(RazorpayOrderResponse.builder()
                        .orderId("order_in_1")
                        .amount(499900L)
                        .currency("INR")
                        .keyId("rzp_test_123")
                        .build());

        CreateHardwareOrderRequest req = CreateHardwareOrderRequest.builder()
                .planId("STARTER")
                .currency("USD") // spoofed; must stay INR for India
                .customer(CustomerDetailsDto.builder()
                        .name("Riyas")
                        .businessName("Spice Hub")
                        .phone("9123456789")
                        .email("riyas@example.com")
                        .country("IN")
                        .build())
                .build();

        Map<String, Object> res = service.createPayment(req);
        assertThat(res.get("currency")).isEqualTo("INR");

        ArgumentCaptor<HardwareOrder> orderCaptor = ArgumentCaptor.forClass(HardwareOrder.class);
        verify(hardwareOrderRepository).save(orderCaptor.capture());
        assertThat(orderCaptor.getValue().getCustomerPhone()).isEqualTo("+919123456789");
    }

    @Test
    void verifyPayment_provisionsInternationalTenantWithCurrencyAndPreventsDoubleReplay() {
        HardwareOrder pending = HardwareOrder.builder()
                .id(UUID.randomUUID())
                .planId("SOFTWARE_ONLY")
                .planName("CafeQR POS Software Only (1 Year)")
                .customerName("Ahmed Waheed")
                .customerPhone("+9607332764")
                .customerEmail("canvascafe2@gmail.com")
                .businessName("Canvas Cafe")
                .posType("CAFE")
                .country("MV")
                .timezone("Indian/Maldives")
                .localCurrencyCode("MVR")
                .razorpayOrderId("order_mv_1")
                .amountPaise(3200L)
                .currency("USD")
                .status("PENDING")
                .build();

        when(razorpayService.verifyPaymentSignature("order_mv_1", "pay_mv_1", "sig_1")).thenReturn(true);
        when(hardwareOrderRepository.findByRazorpayOrderIdForUpdate("order_mv_1")).thenReturn(Optional.of(pending));
        when(hardwareOrderRepository.findByRazorpayPaymentId("pay_mv_1")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("canvascafe2@gmail.com")).thenReturn(Optional.empty());

        UUID clientId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        when(clientRepository.save(any(Client.class))).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(clientId);
            return c;
        });
        when(organizationRepository.save(any(Organization.class))).thenAnswer(inv -> {
            Organization o = inv.getArgument(0);
            o.setId(orgId);
            return o;
        });
        when(roleRepository.findByNameAndClientId("SUPER_ADMIN", clientId))
                .thenReturn(Optional.of(RoleEntity.builder().name("SUPER_ADMIN").build()));

        VerifyHardwareOrderRequest verifyReq = VerifyHardwareOrderRequest.builder()
                .razorpayOrderId("order_mv_1")
                .razorpayPaymentId("pay_mv_1")
                .razorpaySignature("sig_1")
                .build();

        Map<String, Object> result = service.verifyPayment(verifyReq);
        assertThat(result.get("status")).isEqualTo("PAID");
        assertThat(pending.getProvisionedClientId()).isEqualTo(clientId);

        ArgumentCaptor<Client> clientCaptor = ArgumentCaptor.forClass(Client.class);
        verify(clientRepository).save(clientCaptor.capture());
        assertThat(clientCaptor.getValue().getCountry()).isEqualTo("MV");
        assertThat(clientCaptor.getValue().getTimezone()).isEqualTo("Indian/Maldives");
        assertThat(clientCaptor.getValue().getCurrency()).isEqualTo("MVR");
        assertThat(clientCaptor.getValue().getName()).isEqualTo("Canvas Cafe");

        verify(defaultUomService).ensureDefaultUom(clientId);
        verify(defaultCurrencyService).ensureDefaultCurrency(clientId, orgId, "MV");
        verify(authService).seedTenantRoles(clientId, "ONLINE_CHECKOUT");
        verify(emailService).sendWelcomeCredentialsEmail(eq("canvascafe2@gmail.com"), eq("Ahmed Waheed"), anyString(), eq("CafeQR@2764"));
        verify(emailService).sendAdminOrderNotification(eq("pnriyas50@gmail.com"), anyString(), anyString());

        // Webhook arrives right after browser verification -> must be a clean no-op
        when(hardwareOrderRepository.findByRazorpayPaymentId("pay_mv_1")).thenReturn(Optional.of(pending));
        service.handleWebhookCapture("order_mv_1", "pay_mv_1", 3200L, "USD");
        verify(clientRepository, times(1)).save(any(Client.class));
        verify(emailService, times(1)).sendWelcomeCredentialsEmail(any(), any(), any(), any());
    }

    @Test
    void getOrderStatus_omitsPiiFields() {
        HardwareOrder order = HardwareOrder.builder()
                .razorpayOrderId("order_1")
                .razorpayPaymentId("pay_1")
                .status("PAID")
                .planId("SOFTWARE_ONLY")
                .planName("CafeQR POS Software Only (1 Year)")
                .currency("USD")
                .customerEmail("secret@example.com")
                .customerPhone("+9607332764")
                .provisionedClientId(UUID.randomUUID())
                .build();
        when(hardwareOrderRepository.findByRazorpayOrderId("order_1")).thenReturn(Optional.of(order));

        Map<String, Object> status = service.getOrderStatus("order_1");
        assertThat(status.get("status")).isEqualTo("PAID");
        assertThat(status.get("provisioned")).isEqualTo(true);
        assertThat(status).doesNotContainKeys("email", "customerEmail", "phone", "customerPhone");
    }
}
