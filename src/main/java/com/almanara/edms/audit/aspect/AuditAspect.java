package com.almanara.edms.audit.aspect;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.common.repository.BaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditAspect {

    private final AuditLogService auditLogService;
    private final PlatformTransactionManager transactionManager;

    // Reflection is comparatively expensive; the target class set is small
    // and fixed at startup (one per module service), so caching the
    // resolved repository() Method per class avoids re-resolving it via
    // getDeclaredMethod() on every single create/update/delete/purge call
    // across every module.
    private final Map<Class<?>, Method> repositoryMethodCache = new ConcurrentHashMap<>();

    @Pointcut("execution(* com.almanara.edms.common.service.AbstractCrudService.create(..))")
    public void createMethod() {}

    @Pointcut("execution(* com.almanara.edms.common.service.AbstractCrudService.update(..))")
    public void updateMethod() {}

    @Pointcut("execution(* com.almanara.edms.common.service.AbstractCrudService.delete(..))")
    public void deleteMethod() {}

    @Pointcut("execution(* com.almanara.edms.common.service.AbstractCrudService.purge(..))")
    public void purgeMethod() {}

    @Around("createMethod()")
    public Object auditCreate(ProceedingJoinPoint joinPoint) throws Throwable {
        return inTransaction(() -> {
            Object request = joinPoint.getArgs()[0];
            Object result = joinPoint.proceed();
            auditLogService.logAction(getEntityType(joinPoint), extractId(result), "CREATE", null, request);
            return result;
        });
    }

    @Around("updateMethod()")
    public Object auditUpdate(ProceedingJoinPoint joinPoint) throws Throwable {
        return inTransaction(() -> {
            Object[] args = joinPoint.getArgs();
            Serializable id = (Serializable) args[0];
            Object request = args[1];
            Object oldEntity = fetchExistingEntity(joinPoint, id);

            Object result = joinPoint.proceed();

            auditLogService.logAction(getEntityType(joinPoint), id.toString(), "UPDATE", oldEntity, request);
            return result;
        });
    }

    @Around("deleteMethod()")
    public Object auditDelete(ProceedingJoinPoint joinPoint) throws Throwable {
        return inTransaction(() -> {
            Serializable id = (Serializable) joinPoint.getArgs()[0];
            Object oldEntity = fetchExistingEntity(joinPoint, id);

            Object result = joinPoint.proceed();

            auditLogService.logAction(getEntityType(joinPoint), id.toString(), "DELETE", oldEntity, null);
            return result;
        });
    }

    /**
     * NEW: purge() is a permanent, irreversible removal — exactly the kind
     * of action that most needs an audit trail. oldEntity is captured
     * before proceed() runs, since the row (and everything about it) is
     * gone from the database the instant purge() succeeds.
     */
    @Around("purgeMethod()")
    public Object auditPurge(ProceedingJoinPoint joinPoint) throws Throwable {
        return inTransaction(() -> {
            Serializable id = (Serializable) joinPoint.getArgs()[0];
            Object oldEntity = fetchExistingEntity(joinPoint, id);

            Object result = joinPoint.proceed();

            auditLogService.logAction(getEntityType(joinPoint), id.toString(), "PURGE", oldEntity, null);
            return result;
        });
    }

    /**
     * Runs the audited call and its audit write in ONE transaction, so they commit or roll back together and an
     * audit failure fails the mutation (fail-closed). REQUIRED joins the service's own @Transactional or opens the
     * transaction that method then joins, so this holds whichever way this aspect and the transaction advisor are
     * ordered. Checked exceptions roll back too (no audited CRUD method declares one) and are rethrown unchanged.
     */
    private Object inTransaction(AuditedCall call) throws Throwable {
        try {
            return new TransactionTemplate(transactionManager).execute(status -> {
                try {
                    return call.run();
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new CheckedFailure(t);
                }
            });
        } catch (CheckedFailure e) {
            throw e.getCause();
        }
    }

    @FunctionalInterface
    private interface AuditedCall {
        Object run() throws Throwable;
    }

    /** Carries a checked exception through TransactionTemplate (which rolls back on it) to be rethrown as is. */
    private static final class CheckedFailure extends RuntimeException {
        CheckedFailure(Throwable cause) {
            super(cause);
        }
    }

    /**
     * Shared by update/delete/purge — all three need the entity's state
     * (as a flat {@link EntityAuditSnapshot}) as it existed immediately before the operation runs. Looks the
     * entity up directly via the module's repository (not getOrThrow(),
     * which filters to active = true and would miss a row purge() is
     * about to permanently remove if it were already inactive — which is
     * always the case for purge()).
     */
    private Object fetchExistingEntity(ProceedingJoinPoint joinPoint, Serializable id) {
        Object service = joinPoint.getTarget();
        try {
            Method repoMethod = repositoryMethodCache.computeIfAbsent(service.getClass(), clazz -> {
                try {
                    Method m = clazz.getDeclaredMethod("repository");
                    m.setAccessible(true);
                    return m;
                } catch (NoSuchMethodException e) {
                    throw new IllegalStateException(
                            "AbstractCrudService subclass missing repository(): " + clazz, e);
                }
            });

            @SuppressWarnings("unchecked")
            BaseRepository<BaseEntity, Serializable> repository =
                    (BaseRepository<BaseEntity, Serializable>) repoMethod.invoke(service);
            Optional<BaseEntity> oldOpt = repository.findById(id);
            // A flat snapshot, never the entity: serializing its associations recurses (BR-041)
            return EntityAuditSnapshot.of(oldOpt.orElse(null));
        } catch (ReflectiveOperationException | ClassCastException | SecurityException | IllegalStateException e) {
            log.debug("Could not fetch old entity for audit: {}", e.getMessage());
            return null;
        }
    }

    private String getEntityType(ProceedingJoinPoint joinPoint) {
        String className = joinPoint.getTarget().getClass().getSimpleName();
        // e.g., CustomerService → Customer
        if (className.endsWith("Service")) {
            return className.replace("Service", "");
        }
        return className;
    }

    /**
     * Extracts the persisted entity's ID from whatever create() returned.
     * <p>
     * AbstractCrudService.create() returns the mapped response DTO (RES),
     * not the BaseEntity itself — so we try getId() (JavaBean) and then id() (records).
     */
    private String extractId(Object result) {
        if (result == null) {
            return null;
        }
        if (result instanceof BaseEntity baseEntity) {
            return baseEntity.getId() != null ? baseEntity.getId().toString() : null;
        }
        // Try both accessor styles
        for (String accessor : new String[]{"getId", "id"}) {
            try {
                Method idMethod = result.getClass().getMethod(accessor);
                Object id = idMethod.invoke(result);
                return id != null ? id.toString() : null;
            } catch (ReflectiveOperationException e) {
                // try the next accessor name
            }
        }
        log.debug("Could not extract id from audit result: no getId()/id() accessor on {}",
                result.getClass().getName());
        return null;
    }
}