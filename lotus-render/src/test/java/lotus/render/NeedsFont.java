package lotus.render;

import io.github.humbleui.skija.FontMgr;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import net.jqwik.api.lifecycle.AddLifecycleHook;
import net.jqwik.api.lifecycle.LifecycleContext;
import net.jqwik.api.lifecycle.SkipExecutionHook;

/**
 * A test that measures a font family skips itself when the machine does not have it installed under that name (the
 * CI installs Inter, JetBrains Mono, DejaVu and Liberation; a Mac has none of them by default), so it never fails
 * for a font the machine lacks.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
@AddLifecycleHook(NeedsFont.Hook.class)
@interface NeedsFont {

    /** The family the test measures. */
    String value();

    /** Skips a test whose family is not installed. */
    final class Hook implements SkipExecutionHook {

        @Override
        public SkipResult shouldBeSkipped(LifecycleContext context) {
            var family = context.findAnnotation(NeedsFont.class).map(NeedsFont::value);
            return family.filter(f -> !installed(f)).map(f -> SkipResult.skip(f + " is not installed"))
                    .orElse(SkipResult.doNotSkip());
        }

        static boolean installed(String family) {
            try (var set = FontMgr.getDefault().matchFamily(family)) {
                if (set.count() == 0) {
                    return false;
                }
                try (var face = set.getTypeface(0)) {
                    return face != null && face.getFamilyName().equalsIgnoreCase(family);
                }
            }
        }
    }
}
