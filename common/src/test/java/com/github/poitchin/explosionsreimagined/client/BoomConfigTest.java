package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.Test;

class BoomConfigTest {
    /** Cancel on the settings screen puts back a copy, so a setting the copy forgets would not be put back. */
    @Test
    void copiesEverySetting() throws IllegalAccessException {
        BoomConfig changed = new BoomConfig();
        for (Field field : BoomConfig.class.getFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                if (field.getType() == boolean.class) {
                    field.setBoolean(changed, !field.getBoolean(changed));
                } else {
                    field.setFloat(changed, 0.35F);
                }
            }
        }
        BoomConfig copy = changed.copy();
        for (Field field : BoomConfig.class.getFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                assertEquals(field.get(changed), field.get(copy), field.getName());
                assertNotEquals(field.get(new BoomConfig()), field.get(copy), field.getName());
            }
        }
    }
}
