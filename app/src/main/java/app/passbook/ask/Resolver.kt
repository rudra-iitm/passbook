package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.TxnRow
import app.passbook.gmail.PayeeKey
import app.passbook.ui.Masked

/**
 * Turns the words a question used for a payee, a tag or an account into the ledger's own payees, tags and accounts, on the phone.
 * A model never sees the ledger, so it can only pass on what the owner typed; matching it is done here. Payees are matched by their
 * key ([PayeeKey]), the way the Payees page groups them. Words that fit more than one are asked back, never picked.
 */
object Resolver {
    /** One payee as the Payees page knows it: its key, the name it is shown under, and how many payments it has. */
    data class Payee(val key: String, val name: String, val count: Int)

    data class Resolved(val payeeKeys: Set<String>? = null, val payeeNames: List<String> = emptyList(), val tags: Set<String>? = null, val tagNames: List<String> = emptyList(),
        val accounts: List<Account>? = null, val accountWords: String? = null, val routineName: String? = null, val routineIds: Set<Long>? = null,
        /** One person under several spellings: the name they are said by and how many spellings were counted ([Spellings]). */
        val person: String? = null, val spellings: Int = 1,
        /** What the query leaves out ([Exclude]), matched as the filters are: payee keys (one person's spellings and aliases together) and tags. */
        val exKeys: Set<String>? = null, val exPerson: String? = null, val exTags: Set<String>? = null, val exTagNames: List<String> = emptyList(),
        /** The exclusion as it was read, when a word given as a payee turned out to name a category or a tag; the query runs with it. */
        val exclude: Exclude? = null)

    sealed interface Result
    data class Ok(val r: Resolved) : Result
    data class Ask(val outcome: Outcome.Clarify) : Result
    data class Missing(val outcome: Outcome.CantAnswer) : Result

    fun payeeKey(r: TxnRow): String? = PayeeKey.of(r.payeeRaw ?: r.payee)

    /** Every payee in [rows], by key, with the name used most often for it. */
    fun payees(rows: List<TxnRow>): List<Payee> = rows.filter { (it.payeeRaw ?: it.payee) != null }.groupBy { payeeKey(it) }.mapNotNull { (k, list) ->
        if (k == null) null else Payee(k, list.groupingBy { it.payee ?: it.payeeRaw!! }.eachCount().maxBy { it.value }.key, list.size)
    }.sortedByDescending { it.count }

    private fun words(s: String): List<String> = s.lowercase().replace("'", "").replace("’", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    /** Payees the words fit: each word begins a word of the payee's key or name ("swig" fits "Swiggy Instamart"). */
    fun matchPayees(text: String, all: List<Payee>): List<Payee> {
        val q = PayeeKey.of(text)?.split(' ')?.filter { it.isNotEmpty() } ?: words(text)
        if (q.isEmpty()) return emptyList()
        val whole = q.joinToString(" ")
        return all.filter { p ->
            val hay = (p.key.split(' ') + words(p.name) + words(app.passbook.ui.brandAlias(p.name).orEmpty())).toSet()
            p.key == whole || q.all { w -> hay.any { it.startsWith(w) } }
        }
    }

    fun matchTags(text: String, all: Collection<String>): List<String> {
        val q = words(text)
        if (q.isEmpty()) return emptyList()
        all.firstOrNull { it.equals(text.trim(), ignoreCase = true) }?.let { return listOf(it) }
        return all.filter { t -> val w = words(t); q.all { x -> w.any { it.startsWith(x) } } }
    }

    fun label(a: Account): String = if (a.masked.isEmpty()) a.name else "${a.name} ${Masked.digits(a.masked)}"

    fun matchAccounts(text: String, accounts: List<Account>): List<Account> {
        val t = text.trim().lowercase()
        when (t) {
            "card", "cards", "credit card", "credit cards" -> return accounts.filter { it.kind == "card" }
            "bank", "banks", "bank account", "bank accounts", "savings" -> return accounts.filter { it.kind == "bank" }
        }
        accounts.filter { label(it).equals(text.trim(), ignoreCase = true) }.takeIf { it.isNotEmpty() }?.let { return it }
        val digits = t.filter { it.isDigit() }
        val rest = words(t.filter { !it.isDigit() }).filter { it !in setOf("account", "acct", "ac", "my", "the", "a") }
        return accounts.filter { a ->
            (digits.isEmpty() || Masked.digits(a.masked).endsWith(digits) || a.masked.endsWith(digits)) &&
                (rest.isEmpty() || rest.all { w -> words(a.name).any { it.startsWith(w) } })
        }.takeIf { digits.isNotEmpty() || rest.isNotEmpty() }.orEmpty()
    }

    /** Words that name a kind of account ("cards", "bank"), not one account. */
    private fun namesAKind(text: String): Boolean = text.trim().lowercase().let { it.startsWith("card") || it.startsWith("credit card") || it.startsWith("bank") || it == "savings" }

    /**
     * Said when a question about what is owed names accounts ([found], by the [words] it used) and none of them is a card. A bank
     * balance is money the owner has; it is never given as money owed.
     */
    fun notACard(found: List<Account>, words: String): String =
        if (found.size == 1 && !namesAKind(words)) "${label(found[0])} is not a card. What is owed is only said for cards; ask for its balance instead."
        else "No card matches ${quote(words.trim())}. What is owed is only said for cards."

    fun resolve(q: AskQuery, ledger: Ledger, suggest: () -> List<String>): Result {
        val f = q.filters
        var r = Resolved()
        // A routine first: its name is the owner's own, so it wins over a payee or tag that only resembles it. One of the same name is asked about.
        if (f.routine != null) {
            val name = ledger.routines.keys.firstOrNull { it.equals(f.routine.trim(), ignoreCase = true) }
                ?: return Missing(Outcome.CantAnswer("I can't find a routine called ${quote(f.routine)}.", suggest()))
            if (!f.routineExact) {
                val key = PayeeKey.of(name)
                val payees = payees(ledger.rows).filter { (key != null && it.key == key) || it.name.equals(name, ignoreCase = true) }.take(3)
                val tags = ledger.tags.values.flatten().distinctBy { it.lowercase() }.filter { it.equals(name, ignoreCase = true) }
                if (payees.isNotEmpty() || tags.isNotEmpty()) {
                    val plain = f.copy(routine = null, routineExact = false)
                    val choices = listOf(Choice("Your routine $name", q.copy(filters = f.copy(routine = name, routineExact = true)))) +
                        payees.map { Choice("Payee ${it.name}", q.copy(filters = plain.copy(payees = listOf(it.key), payeeExact = true))) } +
                        tags.map { Choice("Tag $it", q.copy(filters = plain.copy(tags = listOf(it), tagExact = true))) }
                    val other = if (payees.isNotEmpty()) "a payee" else "a tag"
                    return Ask(Outcome.Clarify("Your routine and $other are both called ${quote(name)}. Which did you mean?", choices))
                }
            }
            r = r.copy(routineName = name, routineIds = ledger.routines.getValue(name))
        }
        if (f.payees.isNotEmpty()) {
            val all = payees(ledger.rows)
            if (f.payeeExact) {
                val found = all.filter { it.key in f.payees.toSet() }
                if (found.isEmpty()) return Missing(Outcome.CantAnswer("I can't find ${quote(f.payees.joinToString(" or "))} among your payees any more.", suggest()))
                val one = found.size > 1 && Spellings.group(found, ledger.aliases(), ledger.apart()).size == 1
                r = r.copy(payeeKeys = found.map { it.key }.toSet(), payeeNames = found.map { it.name },
                    person = if (one) Spellings.nameOf(found) else null, spellings = if (one) found.size else 1)
            } else {
                val keys = mutableSetOf<String>(); val names = mutableListOf<String>()
                var person: String? = null; var spellings = 1
                var tagInstead: List<String>? = null
                for (text in f.payees) {
                    val m = matchPayees(text, all)
                    when {
                        m.size == 1 -> { keys += m[0].key; names += m[0].name }
                        m.size > 1 -> {
                            // The same person under several spellings is one person, asked about no more.
                            val groups = Spellings.group(m, ledger.aliases(), ledger.apart())
                            if (groups.size == 1) {
                                keys += m.map { it.key }; names += m.map { it.name }
                                if (f.payees.size == 1) { person = Spellings.nameOf(m); spellings = m.size }
                            } else {
                                val shown = groups.take(4)
                                fun label(g: List<Payee>) = Spellings.nameOf(g) + if (g.size > 1) " (${g.size} spellings)" else ""
                                val all = m.map { it.key }
                                val choices = listOf(Choice("All ${m.size} · same person", q.copy(filters = f.copy(payees = all, payeeExact = true)), samePerson = all.toSet())) +
                                    shown.map { g -> Choice(label(g), q.copy(filters = f.copy(payees = g.map { it.key }, payeeExact = true)), samePerson = g.map { it.key }.toSet().takeIf { it.size > 1 }) }
                                return Ask(Outcome.Clarify("Did you mean " + orList(shown.map(::label), groups.size) + "?", choices))
                            }
                        }
                        else -> {
                            // Not a payee: the owner may have used a tag's name ("spent on hill trip").
                            val t = matchTags(text, ledger.tags.values.flatten().distinctBy { it.lowercase() })
                            if (t.size == 1 && f.payees.size == 1 && f.tags.isEmpty()) tagInstead = t
                            else return Missing(Outcome.CantAnswer("I can't find a payee or tag matching ${quote(text)}.", suggest()))
                        }
                    }
                }
                if (tagInstead != null) return resolve(q.copy(filters = f.copy(payees = emptyList(), payeeExact = false, tags = tagInstead, tagExact = true)), ledger, suggest)
                r = r.copy(payeeKeys = keys, payeeNames = names, person = person, spellings = spellings)
            }
        }
        if (f.tags.isNotEmpty()) {
            val all = ledger.tags.values.flatten().distinctBy { it.lowercase() }
            val chosen = mutableListOf<String>()
            for (text in f.tags) {
                val m = if (f.tagExact) all.filter { it.equals(text, ignoreCase = true) } else matchTags(text, all)
                when {
                    m.size == 1 -> chosen += m[0]
                    m.size > 1 -> return Ask(Outcome.Clarify("Which tag: " + orList(m.take(4), m.size) + "?",
                        m.take(4).map { Choice(it, q.copy(filters = f.copy(tags = listOf(it), tagExact = true))) } + Choice(if (m.size == 2) "Both" else "All ${m.size}", q.copy(filters = f.copy(tags = m, tagExact = true)))))
                    else -> return Missing(Outcome.CantAnswer("I can't find a tag called ${quote(text)}.", suggest()))
                }
            }
            r = r.copy(tags = chosen.map { it.lowercase() }.toSet(), tagNames = chosen)
        }
        if (f.account != null) {
            val all = matchAccounts(f.account, ledger.accounts)
            val kind = namesAKind(f.account)
            // What is owed is asked of cards only. A bank account the words also fit is not meant ("juniper" is then the Juniper card,
            // not the Juniper savings account); when they fit no card there is nothing owed to say, and no balance is given in its place.
            val m = if (q.intent == Intent.Balance && q.balance == BalanceOf.CardOwed) all.filter { it.kind == "card" } else all
            when {
                all.isEmpty() -> return Missing(Outcome.CantAnswer("I can't find an account matching ${quote(f.account)}.", suggest()))
                m.isEmpty() -> return Missing(Outcome.CantAnswer(notACard(all, f.account), suggest()))
                m.size > 1 && !kind -> return Ask(Outcome.Clarify("Which account: " + orList(m.map(::label), m.size) + "?",
                    m.map { Choice(label(it), q.copy(filters = f.copy(account = label(it)))) }))
                else -> r = r.copy(accounts = m, accountWords = when {
                    kind && m.all { it.kind == "card" } -> "cards only"
                    kind && m.all { it.kind == "bank" } -> "bank accounts only"
                    else -> m.joinToString(" and ") { label(it) }
                })
            }
        }
        return exclusions(q, ledger, r)
    }

    /**
     * The names [AskQuery.exclude] leaves out, matched on the phone. A payee fitting several people is asked back; one fitting nothing
     * (nor a tag or a category of that name) is asked back too, with the way to leave nothing out, never quietly ignored.
     */
    private fun exclusions(q: AskQuery, ledger: Ledger, r0: Resolved): Result {
        val x = q.exclude
        if (x.empty) return Ok(r0)
        var r = r0
        /** The question with [part] no longer left out. */
        fun dropping(part: Exclude): Choice {
            val rest = part.let { if (it.payees.isEmpty()) it.copy(payeeExact = false, minMinor = null, maxMinor = null) else it }.let { if (it.tags.isEmpty()) it.copy(tagExact = false) else it }
            return Choice(if (rest.empty) "Leave nothing out" else "Leave out only the rest", q.copy(exclude = rest))
        }
        if (x.payees.isNotEmpty()) {
            val all = payees(ledger.rows)
            val found = mutableListOf<Payee>()
            if (x.payeeExact) {
                found += all.filter { it.key in x.payees.toSet() }
                if (found.isEmpty()) return Ask(Outcome.Clarify("I can't find ${quote(x.payees.joinToString(" or "))} among your payees any more, so nothing can be left out for them.", listOf(dropping(x.copy(payees = emptyList())))))
            } else for (text in x.payees) {
                val m = matchPayees(text, all)
                when {
                    m.size == 1 -> found += m
                    m.size > 1 -> {
                        val groups = Spellings.group(m, ledger.aliases(), ledger.apart())
                        if (groups.size == 1) found += m
                        else {
                            fun label(g: List<Payee>) = Spellings.nameOf(g) + if (g.size > 1) " (${g.size} spellings)" else ""
                            val others = x.payees - text
                            val choices = groups.take(4).map { g -> Choice("Leave out ${label(g)}", q.copy(exclude = x.copy(payees = g.map { it.key }, payeeExact = true)), samePerson = g.map { it.key }.toSet().takeIf { it.size > 1 }) } +
                                Choice("Leave out all ${m.size} · same person", q.copy(exclude = x.copy(payees = m.map { it.key }, payeeExact = true)), samePerson = m.map { it.key }.toSet())
                            return Ask(Outcome.Clarify("Leave out which: " + orList(groups.take(4).map(::label), groups.size) + "?", if (others.isEmpty()) choices else choices.take(4)))
                        }
                    }
                    else -> {
                        // Not a payee: the owner may have named a tag or a category ("without hill trip", "excluding rent").
                        val t = matchTags(text, ledger.tags.values.flatten().distinctBy { it.lowercase() })
                        val c = Vocab.category(text) ?: ledger.categories.own.firstOrNull { it.name.equals(text.trim(), ignoreCase = true) }?.name
                        val rest = x.copy(payees = x.payees - text)
                        fun again(e: Exclude): Result = when (val inner = resolve(q.copy(exclude = e), ledger) { emptyList() }) { is Ok -> Ok(inner.r.copy(exclude = inner.r.exclude ?: e)); else -> inner }
                        if (!x.sized && c != null) return again(rest.copy(categories = (rest.categories + c).distinct()))
                        if (!x.sized && t.size == 1) return again(rest.copy(tags = (rest.tags + t).distinct(), tagExact = true))
                        return Ask(Outcome.Clarify("I can't find ${quote(text)} among your payees, so I can't leave it out.", sizedPayments(q, ledger) + dropping(rest)))
                    }
                }
            }
            // The owner said these spellings are one person: leaving one out leaves out all of them.
            val keys = found.map { it.key }.toMutableSet()
            for (set in ledger.aliases()) if (set.any { it in keys }) keys += set
            val everyone = all.filter { it.key in keys }
            r = r.copy(exKeys = keys, exPerson = if (Spellings.group(everyone, ledger.aliases(), ledger.apart()).size == 1) Spellings.nameOf(everyone) else everyone.joinToString(" or ") { it.name })
        }
        if (x.tags.isNotEmpty()) {
            val all = ledger.tags.values.flatten().distinctBy { it.lowercase() }
            val chosen = mutableListOf<String>()
            for (text in x.tags) {
                val m = if (x.tagExact) all.filter { it.equals(text, ignoreCase = true) } else matchTags(text, all)
                when {
                    m.size == 1 -> chosen += m[0]
                    m.size > 1 -> return Ask(Outcome.Clarify("Leave out which tag: " + orList(m.take(4), m.size) + "?", m.take(4).map { Choice("Leave out $it", q.copy(exclude = x.copy(tags = listOf(it), tagExact = true))) }))
                    else -> return Ask(Outcome.Clarify("I can't find a tag called ${quote(text)}, so I can't leave it out.", listOf(dropping(x.copy(tags = x.tags - text)))))
                }
            }
            r = r.copy(exTags = chosen.map { it.lowercase() }.toSet(), exTagNames = chosen)
        }
        for (t in x.titles) if (ledger.titles.values.none { it.contains(t.trim(), ignoreCase = true) })
            return Ask(Outcome.Clarify("No payment has a title like ${quote(t)}, so I can't leave it out.", listOf(dropping(x.copy(titles = x.titles - t)))))
        return Ok(r)
    }

    /** For an amount left out with a payee that fits nothing: the payments of that size in the question's period, each a way to leave out just it. */
    private fun sizedPayments(q: AskQuery, ledger: Ledger): List<Choice> {
        val x = q.exclude
        if (!x.sized) return emptyList()
        val span = (q.period ?: Periods.default(q))?.let { Periods.resolve(it, ledger.today) }
        return ledger.rows.filter { t ->
            val a = kotlin.math.abs(t.amountMinor)
            t.amountMinor < 0 && (x.minMinor == null || a >= x.minMinor) && (x.maxMinor == null || a <= x.maxMinor) &&
                (span == null || span.holds(t.cashflowMonth, java.time.Instant.ofEpochMilli(t.postedAt).atZone(ledger.zone).toLocalDate()))
        }.sortedByDescending { it.postedAt }.take(3).map { t ->
            Choice("Leave out ${Executor.rs(-t.amountMinor)} to ${t.payee ?: "an unknown payee"} on ${Executor.day(t, ledger)}",
                q.copy(exclude = x.copy(payees = emptyList(), payeeExact = false, minMinor = null, maxMinor = null, ids = (x.ids + t.id).distinct())))
        }
    }

    private fun quote(s: String) = "“$s”"
    private fun orList(names: List<String>, total: Int): String = when {
        names.size == 1 -> names[0]
        total > names.size -> names.joinToString(", ") + " or another"
        else -> names.dropLast(1).joinToString(", ") + " or " + names.last()
    }
}
