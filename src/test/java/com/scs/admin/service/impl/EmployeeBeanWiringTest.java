package com.scs.admin.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Component;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The application only starts when every dependency of every bean is itself a bean. A mock in a unit test hides a
 * missing one (this is how a PasswordEncoder that does not exist in this project once stopped the whole API from
 * starting). So this checks, without a database, that everything the Employee Management classes ask Spring for is
 * really a bean of the application.
 */
class EmployeeBeanWiringTest {

    private static final String BASE = "com.scs.admin";

    /** Beans the application gets from the framework (not from its own classes) that these classes may use. */
    private static final Set<Class<?>> FRAMEWORK_BEANS = Set.of(ObjectMapper.class);

    @SuppressWarnings("unchecked")
    private static final Class<? extends Annotation>[] STEREOTYPES = new Class[]{
            org.springframework.stereotype.Component.class, org.springframework.stereotype.Service.class,
            org.springframework.stereotype.Controller.class, org.springframework.web.bind.annotation.RestController.class,
            org.springframework.context.annotation.Configuration.class, org.springframework.stereotype.Repository.class};

    private static Set<Class<?>> beanTypes() throws Exception {
        Set<Class<?>> types = new HashSet<>(FRAMEWORK_BEANS);

        ClassPathScanningCandidateComponentProvider components = new ClassPathScanningCandidateComponentProvider(false);
        for (Class<? extends Annotation> a : STEREOTYPES) {
            components.addIncludeFilter(new AnnotationTypeFilter(a));
        }
        for (BeanDefinition d : components.findCandidateComponents(BASE)) {
            types.add(Class.forName(d.getBeanClassName()));
        }

        // Spring Data repositories are interfaces
        ClassPathScanningCandidateComponentProvider repositories = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(org.springframework.beans.factory.annotation.AnnotatedBeanDefinition d) {
                return d.getMetadata().isInterface();
            }
        };
        repositories.addIncludeFilter(new AssignableTypeFilter(Repository.class));
        for (BeanDefinition d : repositories.findCandidateComponents(BASE)) {
            types.add(Class.forName(d.getBeanClassName()));
        }

        // @Bean methods of the configuration classes
        for (Class<?> c : new ArrayList<>(types)) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.isAnnotationPresent(Bean.class)) {
                    types.add(m.getReturnType());
                }
            }
        }
        return types;
    }

    private static boolean isBean(Class<?> wanted, Set<Class<?>> beans) {
        return beans.stream().anyMatch(wanted::isAssignableFrom);
    }

    /** Every class of the Employee Management feature that Spring creates. */
    private static List<Class<?>> employeeBeans(Set<Class<?>> beans) {
        Set<String> names = Set.of("EmployeeServiceImpl", "DepartmentServiceImpl", "ShiftServiceImpl", "ShiftPolicyService",
                "EmployeeSessionGuard", "EmployeeCallerResolver", "EmployeeNotificationService", "EmployeeController",
                "DepartmentController", "ShiftController", "EmployeeMasterDataInitializer", "EmployeeExceptionHandler",
                "AESFilter", "AESController", "AuthController");
        List<Class<?>> out = new ArrayList<>();
        for (Class<?> c : beans) {
            if (names.contains(c.getSimpleName())) {
                out.add(c);
            }
        }
        return out;
    }

    @Test
    void everyDependencyOfTheEmployeeManagementBeansIsARealBean() throws Exception {
        Set<Class<?>> beans = beanTypes();
        List<Class<?>> mine = employeeBeans(beans);
        assertTrue(mine.size() >= 12, "the scan should find the Employee Management beans, found " + mine);

        List<String> missing = new ArrayList<>();
        for (Class<?> c : mine) {
            // the constructor Spring uses: the @Autowired one, or the only one
            Constructor<?>[] constructors = c.getDeclaredConstructors();
            Constructor<?> used = Arrays.stream(constructors).filter(k -> k.isAnnotationPresent(Autowired.class)).findFirst()
                    .orElse(constructors.length == 1 ? constructors[0] : null);
            if (used != null) {
                for (Parameter p : used.getParameters()) {
                    if (p.isAnnotationPresent(Value.class)) {
                        continue;
                    }
                    if (!isBean(p.getType(), beans)) {
                        missing.add(c.getSimpleName() + " constructor needs " + p.getType().getName());
                    }
                }
            }
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(Autowired.class) && !isBean(f.getType(), beans)) {
                    missing.add(c.getSimpleName() + " field needs " + f.getType().getName());
                }
            }
        }
        assertTrue(missing.isEmpty(), "These are not beans of the application: " + missing);
    }

    @Test
    void theScanSeesWhatTheApplicationHasAndLacks() throws Exception {
        Set<Class<?>> beans = beanTypes();
        assertTrue(isBean(com.scs.admin.repositories.UserDetailsRepository.class, beans), "a Spring Data repository");
        assertTrue(isBean(org.springframework.security.crypto.password.PasswordEncoder.class, beans), "the @Bean PasswordEncoder of SecurityConfig");
    }
}
