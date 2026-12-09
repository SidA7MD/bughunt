package app.bughunt.identity;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Access rule of an API operation, the same as its {@code x-roles} in the contract (docs/07-security.md, API5).
 * Every {@code /v1} handler carries one; an architecture test refuses an endpoint without it or one that differs
 * from the contract.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Access {

    Audience[] value();

    /** Sign-out stays possible for a suspended account; everything else answers 403 ACCOUNT_SUSPENDED. */
    boolean allowSuspended() default false;
}
