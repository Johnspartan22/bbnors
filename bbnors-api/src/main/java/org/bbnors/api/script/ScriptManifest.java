package org.bbnors.api.script;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Metadata for a script, read by {@link ScriptRegistry} and shown in the sidebar panel.
 * Optional: unannotated scripts are listed under their class's simple name.
 *
 * <pre>{@code
 * @ScriptManifest(
 *     id = "woodcutter",
 *     name = "Woodcutter",
 *     version = "1.1",
 *     author = "notkashez",
 *     category = Category.SKILLING,
 *     description = "Chops trees and banks the logs.",
 *     requirements = {"Any axe in inventory or equipped", "Woodcutting 1"},
 *     startLocation = "Any trees near a bank (Lumbridge, Draynor, Varrock west)",
 *     tags = {"woodcutting", "banking", "f2p"})
 * public final class Woodcutter extends TaskScript { ... }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ScriptManifest {

    /** Unique, stable identifier used to select the script ([a-z0-9-]+). */
    String id();

    /** Display name. */
    String name() default "";

    /** One or two sentences: what the script does. */
    String description() default "";

    String version() default "1.0";

    /** Who wrote it. Shown in the panel as "by ...". */
    String author() default "";

    /** Grouping in the panel; use the {@link Category} constants or any free-form string. */
    String category() default Category.OTHER;

    /** Things the account needs (items, levels, quests). Shown as a checklist in the panel. */
    String[] requirements() default {};

    /** Where to start the script, in plain words. */
    String startLocation() default "";

    /** Search keywords for the panel's filter box. */
    String[] tags() default {};

    /** True if the script needs a members world. */
    boolean members() default false;

    /**
     * False hides the script from the panel without deleting it (work in progress, broken,
     * test-only). It can still be started by id from the config panel.
     */
    boolean enabled() default true;

    /** Standard category names. */
    final class Category {
        public static final String COMBAT = "Combat";
        public static final String SKILLING = "Skilling";
        public static final String MONEY = "Money making";
        public static final String QUEST = "Quest";
        public static final String UTILITY = "Utility";
        public static final String EXAMPLE = "Example";
        public static final String OTHER = "Other";

        private Category() { }
    }
}
