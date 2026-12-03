package app.passbook.ask

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What never leaves the phone in full-context mode, whatever field it turns up in. Invented numbers and keys only. */
class AskRedactTest {
    @Test fun fullAccountAndCardNumbersKeepOnlyTheirLastFour() {
        assertEquals("Paid from ••3141", AskPrivacy.redact("Paid from 918020034563141"))
        assertEquals("Card ••4242 used", AskPrivacy.redact("Card 4111 2222 3333 4242 used"))
        assertEquals("ref ••7890", AskPrivacy.redact("ref 1234-5678-7890"))
        assertEquals("UPI ••3210@okbank", AskPrivacy.redact("UPI 9876543210@okbank"))
    }

    @Test fun ordinaryFiguresDatesAndShortNumbersStay() {
        val s = "You spent ₹1,05,000 on 2026-11-03, 12 payments, card ••2718, at 10:30"
        assertEquals(s, AskPrivacy.redact(s))
        assertEquals("₹105000.50", AskPrivacy.redact("₹105000.50"))
    }

    @Test fun keysTokensAndSecretsAreRemoved() {
        val key = "AIzaSyInventedKeyForTests_0123456789abcd"
        assertFalse(AskPrivacy.redact("key=$key").contains("AIza"))
        assertFalse(AskPrivacy.redact("token ya29.a0InventedTokenValue-xyz").contains("ya29"))
        assertFalse(AskPrivacy.redact("Authorization: Bearer abcdefghijklmnop123").contains("abcdefghijklmnop"))
        // A statement password is removed wherever it turns up, even as part of a note.
        assertEquals("note: pw ${AskPrivacy.REMOVED} for the PDF", AskPrivacy.redact("note: pw kite1987 for the PDF", listOf("kite1987")))
    }

    @Test fun longTextLikeAnEmailOrStatementIsCut() {
        val email = "Dear Customer, " + "Your account XX3141 was debited with INR 500.00 on 03-11-26. ".repeat(40)
        val out = AskPrivacy.redact(email)
        assertTrue(out.length <= AskPrivacy.MAX_TEXT)
        // In JSON, every short field is cut; the conversation's own text fields are not cut but still lose numbers and keys.
        val j = JSONObject().put("payee", email).put("text", "My card is 4111222233334242").put("nested", JSONArray().put(JSONObject().put("bank_wrote", email)))
        val r = AskPrivacy.redact(j, listOf("kite1987"))
        assertTrue(r.getString("payee").length <= AskPrivacy.MAX_TEXT)
        assertEquals("My card is ••4242", r.getString("text"))
        assertTrue(r.getJSONArray("nested").getJSONObject(0).getString("bank_wrote").length <= AskPrivacy.MAX_TEXT)
    }

    @Test fun numbersAndGeminisOwnTokenAreLeftAlone() {
        val sig = "Q2lz" + "9".repeat(30) + "dGhvdWdodA=="
        val j = JSONObject().put("rupees", 123456789012L).put("thoughtSignature", sig).put("ok", true)
        val r = AskPrivacy.redact(j)
        assertEquals(123456789012L, r.getLong("rupees"))
        assertEquals(sig, r.getString("thoughtSignature"))
        assertTrue(r.getBoolean("ok"))
    }
}
