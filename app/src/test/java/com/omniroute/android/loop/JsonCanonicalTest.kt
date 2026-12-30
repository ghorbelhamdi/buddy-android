package com.omniroute.android.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Two documents that mean the same thing have to come out as the same string. */
class JsonCanonicalTest {

    @Test
    fun keyOrderStopsMattering() {
        assertEquals(
            JsonCanonical.of("""{"path":"a.txt","mode":"read"}"""),
            JsonCanonical.of("""{"mode":"read","path":"a.txt"}""")
        )
    }

    @Test
    fun whitespaceStopsMattering() {
        assertEquals(
            JsonCanonical.of("""{"a":1}"""),
            JsonCanonical.of("{\n  \"a\" :  1\n}")
        )
    }

    @Test
    fun nestedObjectsAreSortedToo() {
        assertEquals(
            JsonCanonical.of("""{"outer":{"b":2,"a":1}}"""),
            JsonCanonical.of("""{"outer":{"a":1,"b":2}}""")
        )
    }

    @Test
    fun arraysKeepTheirOrderBecauseItIsPartOfTheArguments() {
        assertNotEquals(JsonCanonical.of("""{"xs":[1,2]}"""), JsonCanonical.of("""{"xs":[2,1]}"""))
        assertEquals(JsonCanonical.of("""{"xs":[1,2]}"""), JsonCanonical.of("""{ "xs" : [ 1 , 2 ] }"""))
    }

    @Test
    fun anEscapedCharacterAndItsLiteralAreTheSameString() {
        assertEquals(JsonCanonical.of("""{"a":"\u0041"}"""), JsonCanonical.of("""{"a":"A"}"""))
        assertEquals(JsonCanonical.of("""{"a":"x\"y"}"""), JsonCanonical.of("""{"a":"x\u0022y"}"""))
    }

    @Test
    fun aQuoteInsideAValueSurvivesTheRewrite() {
        val canonical = JsonCanonical.of("""{"cmd":"echo \"hi\""}""")

        assertEquals("""{"cmd":"echo \"hi\""}""", canonical)
    }

    @Test
    fun numbersAreKeptAsWritten() {
        // Stability across two calls is the point, not numeric equality: rewriting 1.50 to 1.5 would be a chance to
        // change a value the model meant.
        assertEquals("""{"n":1.50}""", JsonCanonical.of("""{"n":1.50}"""))
    }

    @Test
    fun aDuplicateKeyCollapsesToTheLastValue() {
        assertEquals("""{"a":2}""", JsonCanonical.of("""{"a":1,"a":2}"""))
    }

    @Test
    fun emptyContainersAreStable() {
        assertEquals("{}", JsonCanonical.of(" { } "))
        assertEquals("[]", JsonCanonical.of("[]"))
    }

    @Test
    fun invalidJsonComesBackTrimmedAndOtherwiseUntouched() {
        // A guard must not throw on a model's malformed arguments: two identical broken strings are still identical.
        assertEquals("{not json", JsonCanonical.of("  {not json  "))
        assertEquals("", JsonCanonical.of("   "))
    }

    @Test
    fun trailingTextAfterAValueIsTreatedAsInvalid() {
        assertEquals("""{"a":1} extra""", JsonCanonical.of("""{"a":1} extra"""))
    }
}
