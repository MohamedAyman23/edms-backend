package com.almanara.edms.common.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.consignee.ConsigneeRepository;
import com.almanara.edms.containertype.ContainerTypeRepository;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.freightforwarder.FreightForwarderRepository;
import com.almanara.edms.hr.department.entity.Department;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapperImpl;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.employee.service.EmployeeService;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.incoterm.IncotermRepository;
import com.almanara.edms.notifyparty.NotifyPartyRepository;
import com.almanara.edms.port.PortRepository;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.SessionRevocationService;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapperImpl;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ContainerService;
import com.almanara.edms.shipment.service.GovernmentFileService;
import com.almanara.edms.shipment.service.ShipmentService;
import com.almanara.edms.shippingline.ShippingLineRepository;
import com.almanara.edms.shippingterm.ShippingTermRepository;
import com.almanara.edms.support.LoopbackContainers;

/**
 * B5 against a real PostgreSQL, through the real ShipmentService / EmployeeService list endpoints:
 * relation filters (customer.id) and UUID-typed filters (departmentId) must filter instead of failing.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class RelationFilterFlowPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void cleanTables() throws SQLException {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                    POSTGRES.getPassword()); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.shipments");
                st.execute("DELETE FROM edms.customers");
                st.execute("DELETE FROM edms.employees");
                st.execute("DELETE FROM edms.departments");
            }
        });
    }

    // ---------------------------------------------------------------- shipments (relation filter)

    @Test
    void shipmentsCanBeFilteredByCustomerIdEq() {
        runner().run(context -> {
            Fixture f = shipmentFixture(context);

            var page = f.findAll(List.of("customer.id:eq:" + f.customerA.getId()));

            assertThat(page.content()).extracting(r -> r.shipmentNumber()).containsExactlyInAnyOrder("SHP-A1", "SHP-A2");
        });
    }

    @Test
    void shipmentsCanBeFilteredByCustomerIdIn() {
        runner().run(context -> {
            Fixture f = shipmentFixture(context);

            var page = f.findAll(List.of("customer.id:in:" + f.customerA.getId() + "," + f.customerB.getId()));

            assertThat(page.content()).extracting(r -> r.shipmentNumber())
                    .containsExactlyInAnyOrder("SHP-A1", "SHP-A2", "SHP-B1");
        });
    }

    @Test
    void invalidCustomerUuidIsAnInvalidFilter() {
        runner().run(context -> {
            Fixture f = shipmentFixture(context);

            assertThatThrownBy(() -> f.findAll(List.of("customer.id:eq:not-a-uuid")))
                    .isInstanceOf(InvalidFilterException.class)
                    .hasMessageContaining("Cannot convert value 'not-a-uuid'");
        });
    }

    @Test
    void existingSimpleFilterStillWorks() {
        runner().run(context -> {
            Fixture f = shipmentFixture(context);

            var page = f.findAll(List.of("shipmentNumber:eq:SHP-B1"));

            assertThat(page.content()).extracting(r -> r.shipmentNumber()).containsExactly("SHP-B1");
        });
    }

    // ---------------------------------------------------------------- employees (plain UUID filter)

    @Test
    void employeesCanBeFilteredByDepartmentId() {
        runner().run(context -> {
            EmployeeRepository employees = context.getBean(EmployeeRepository.class);
            DepartmentRepository departments = context.getBean(DepartmentRepository.class);
            Department sales = department(departments, "SAL", "Sales");
            Department ops = department(departments, "OPS", "Operations");
            employee(employees, "EMP-1", sales.getId());
            employee(employees, "EMP-2", ops.getId());
            employee(employees, "EMP-3", sales.getId());
            EmployeeService service = new EmployeeService(employees, new EmployeeMapperImpl(), departments,
                    context.getBean(PositionRepository.class), context.getBean(UserRepository.class),
                    context.getBean(RoleRepository.class), mock(PasswordEncoder.class),
                    mock(SequenceNumberService.class), mock(SessionRevocationService.class),
                    mock(AuditLogService.class));

            var page = service.findAll(List.of("departmentId:eq:" + sales.getId()), null, PageRequest.of(0, 50));
            assertThat(page.content()).extracting(r -> r.employeeCode()).containsExactlyInAnyOrder("EMP-1", "EMP-3");

            assertThatThrownBy(() -> service.findAll(List.of("departmentId:eq:nope"), null, PageRequest.of(0, 5)))
                    .isInstanceOf(InvalidFilterException.class)
                    .hasMessageContaining("Cannot convert value 'nope'");
            assertThat(service.findAll(List.of("employeeCode:eq:EMP-2"), null, PageRequest.of(0, 50)).content())
                    .extracting(r -> r.employeeCode()).containsExactly("EMP-2");
        });
    }

    // ---------------------------------------------------------------- fixtures

    /**
     * ShipmentService.findAll overrides the base method without @Transactional, so mapping the lazy customer
     * needs a surrounding session here; the filter behaviour under test is unaffected.
     */
    private record Fixture(ShipmentService service, TransactionTemplate tx, Customer customerA, Customer customerB) {

        com.almanara.edms.common.dto.PageResponse<com.almanara.edms.shipment.dto.ShipmentResponse> findAll(
                List<String> filters) {
            return tx.execute(status -> service.findAll(filters, null, PageRequest.of(0, 50)));
        }
    }

    private Fixture shipmentFixture(AssertableApplicationContext context) {
        CustomerRepository customers = context.getBean(CustomerRepository.class);
        ShipmentRepository shipments = context.getBean(ShipmentRepository.class);
        Customer a = customer(customers, "CUST-A");
        Customer b = customer(customers, "CUST-B");
        shipment(shipments, "SHP-A1", a);
        shipment(shipments, "SHP-A2", a);
        shipment(shipments, "SHP-B1", b);

        ShipmentService service = new ShipmentService(shipments, new ShipmentMapperImpl(mock(ContainerMapper.class)),
                customers, context.getBean(ConsigneeRepository.class), context.getBean(NotifyPartyRepository.class),
                context.getBean(PortRepository.class), context.getBean(IncotermRepository.class),
                context.getBean(ShippingTermRepository.class), context.getBean(ShippingLineRepository.class),
                context.getBean(FreightForwarderRepository.class), context.getBean(GeneratedDocumentRepository.class),
                mock(ContainerService.class), mock(ContainerMapper.class), mock(SequenceNumberService.class),
                context.getBean(ContainerTypeRepository.class), mock(GovernmentFileService.class));
        return new Fixture(service, new TransactionTemplate(context.getBean(PlatformTransactionManager.class)), a, b);
    }

    private static Customer customer(CustomerRepository repository, String code) {
        Customer c = new Customer();
        c.setCustomerCode(code);
        c.setCompanyName("Company " + code);
        return repository.saveAndFlush(c);
    }

    private static void shipment(ShipmentRepository repository, String number, Customer customer) {
        Shipment s = new Shipment();
        s.setShipmentNumber(number);
        s.setCustomer(customer);
        repository.saveAndFlush(s);
    }

    private static Department department(DepartmentRepository repository, String code, String name) {
        Department d = new Department();
        d.setCode(code);
        d.setName(name);
        return repository.saveAndFlush(d);
    }

    private static void employee(EmployeeRepository repository, String code, UUID departmentId) {
        Employee e = new Employee();
        e.setEmployeeCode(code);
        e.setFirstName("First " + code);
        e.setLastName("Last " + code);
        e.setHireDate(LocalDate.of(2026, 1, 1));
        e.setDepartmentId(departmentId);
        repository.saveAndFlush(e);
    }
}
