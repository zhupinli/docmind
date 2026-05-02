package docmind.common.annotation;

import docmind.common.aspect.RateLimitAspect;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Method-level rate limit annotation.
 *
 * <p>Multiple annotations can be applied to the same method. Each annotation
 * represents one independent rate limit rule with its own dimension, count,
 * interval, and time unit.</p>
 *
 * <pre>
 * &#64;RateLimit(dimension = Dimension.GLOBAL, count = 100)
 * &#64;RateLimit(dimension = Dimension.IP, count = 5)
 * public Result query() { ... }
 * </pre>
 *
 * @see RateLimitAspect
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(RateLimit.Container.class)
public @interface RateLimit {

  /**
   * Rate limit dimension.
   */
  enum Dimension {
    /**
     * Global limit shared by all requests.
     */
    GLOBAL,
    /**
     * Per-client-IP limit.
     */
    IP,
    /**
     * Per-user limit.
     */
    USER
  }

  /**
   * Dimension for this independent rate limit rule.
   */
  Dimension dimension() default Dimension.GLOBAL;

  /**
   * Maximum request count allowed in the configured time window.
   */
  double count();

  /**
   * Time window size.
   */
  long interval() default 1;

  /**
   * Time window unit.
   */
  TimeUnit timeUnit() default TimeUnit.SECONDS;

  /**
   * Reserved timeout setting for future blocking limit strategies.
   */
  long timeout() default 0;

  /**
   * Optional fallback method name.
   *
   * <p>The fallback method must be declared on the same class. It can either
   * have no parameters or the same parameter list as the original method.</p>
   */
  String fallback() default "";

  /**
   * Supported time units.
   */
  enum TimeUnit {
    MILLISECONDS, SECONDS, MINUTES, HOURS, DAYS
  }

  /**
   * Repeatable annotation container.
   */
  @Target(ElementType.METHOD)
  @Retention(RetentionPolicy.RUNTIME)
  @interface Container {
    RateLimit[] value();
  }
}
