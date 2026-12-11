package app.passbook.data

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * One of the owner's own categories. [parentId] makes it a subcategory of a built-in category or of one of the owner's top-level ones;
 * a subcategory takes its parent's kind. [glyph] names one of the app's own marks (app.passbook.ui.Glyph) and [hue] indexes the chart
 * colours (app.passbook.ui.PbData.hues); null for either keeps the parent's, or the default.
 */
data class OwnCategory(val id: Long, val name: String, val kind: String, val parentId: Long? = null, val glyph: String? = null, val hue: Int? = null)

/**
 * The owner's categories and subcategories, and their recolouring of the built-in ones. Pure: every change returns a new book, and is
 * refused, with a reason in words, when it would break a rule. The built-in list ([Seed]) is never changed: its names, kinds and ids
 * stay exactly as they are, so a ledger with no categories of the owner's comes out exactly as before.
 *
 * Rules: ids come from a reserved range ([FIRST_ID] up) and are never reused, even after a delete ([next] only grows); one level of
 * nesting only; names are unique within a parent (ignoring case), never a built-in name, and a top-level name repeats no other
 * category's name at all, so a parent is always known by its name alone (the budget keeps limits by name).
 */
data class CategoryBook(val own: List<OwnCategory> = emptyList(), val looks: Map<Long, Look> = emptyMap(), val next: Long = FIRST_ID) {
    data class Look(val glyph: String? = null, val hue: Int? = null)

    sealed interface Edit {
        data class Done(val book: CategoryBook, val id: Long) : Edit
        data class Refused(val reason: String) : Edit
    }

    /** What a delete does: the new book, and every id whose payments, rules and choices move, with where they move to. */
    data class Removal(val book: CategoryBook, val moves: Map<Long, Long>)

    companion object {
        const val FIRST_ID = 10_000L
        const val MAX_NAME = 32
        /**
         * Built-in categories that take no subcategories: what the money itself decides (own transfers, card bills, investments, cash
         * moved) and money back with no payment matched to it. Many rules find these by their exact id or name, so a subcategory of one
         * would quietly fall out of those rules.
         */
        val NO_CHILDREN: Set<Long> = setOf(Seed.OWN_TRANSFER, 10L, 15L, Seed.CASH, Seed.REFUND)
        private val seedById = Seed.categories.associateBy { it.id }
    }

    private val byId: Map<Long, OwnCategory> = own.associateBy { it.id }

    fun isOwn(id: Long?): Boolean = id != null && id >= FIRST_ID
    fun own(id: Long?): OwnCategory? = id?.let(byId::get)

    /** The parent a category counts in, or null for a top-level one. A stored parent that no longer exists, or that is itself a subcategory, is none. */
    fun parentOf(id: Long?): Long? {
        val c = own(id) ?: return null
        val p = c.parentId ?: return null
        if (p == c.id) return null
        if (p in seedById) return p.takeIf { it !in NO_CHILDREN }
        return byId[p]?.takeIf { it.parentId == null }?.id
    }

    /** The top-level category [id] is counted in: its parent, or itself. */
    fun rootOf(id: Long?): Long? = parentOf(id) ?: id

    /** The owner's categories whose stored parent is gone: shown and counted as top-level, and listed so the owner can see it. */
    val orphans: List<OwnCategory> get() = own.filter { it.parentId != null && parentOf(it.id) == null }

    fun children(id: Long): List<OwnCategory> = own.filter { parentOf(it.id) == id }.sortedBy { it.name.lowercase() }
    fun hasChildren(id: Long): Boolean = own.any { parentOf(it.id) == id }

    fun kindOf(id: Long?): String? {
        if (id == null) return null
        seedById[id]?.let { return it.kind }
        val c = byId[id] ?: return null
        return parentOf(id)?.let(::kindOf) ?: c.kind
    }

    fun name(id: Long?): String? = id?.let { seedById[it]?.name ?: byId[it]?.name }

    /**
     * The name of the top-level category [id] counts in: a subcategory's parent's name; otherwise the row's own [fallback] name, exactly
     * as it always was (the ledger's join gives it).
     */
    fun rootName(id: Long?, fallback: String? = null): String? = parentOf(id)?.let(::name) ?: fallback

    /** "Transport › Office travel" for a subcategory; a top-level category's name alone. */
    fun label(id: Long?): String? = name(id)?.let { n -> parentOf(id)?.let { "${name(it)} › $n" } ?: n }

    fun category(id: Long?): Category? = id?.let { seedById[it] ?: byId[it]?.let { c -> Category(c.id, c.name, kindOf(c.id)!!) } }

    /** Every category as the ledger's table holds it: the built-in list exactly as [Seed] has it, then the owner's. */
    fun rows(): List<Category> = Seed.categories + own.map { Category(it.id, it.name, kindOf(it.id)!!) }

    /** Top-level categories: the built-in ones, then the owner's (orphans included), in name order. */
    fun topLevel(): List<Category> = Seed.categories + own.filter { parentOf(it.id) == null }.sortedBy { it.name.lowercase() }.map { Category(it.id, it.name, kindOf(it.id)!!) }

    fun canHoldChildren(id: Long): Boolean = when {
        id in seedById -> id !in NO_CHILDREN
        else -> byId[id]?.let { parentOf(it.id) == null } == true
    }

    /** The glyph and hue the owner chose for [id], a subcategory falling back to its parent's. Null parts mean "the app's default". */
    fun look(id: Long?): Look {
        if (id == null) return Look()
        val c = byId[id] ?: return looks[id] ?: Look()
        val parent = parentOf(id)?.let(::look) ?: Look()
        return Look(c.glyph ?: parent.glyph, c.hue ?: parent.hue)
    }

    private fun nameProblem(raw: String, parentId: Long?, except: Long?): String? {
        val name = raw.trim()
        if (name.isEmpty()) return "Give it a name."
        if (name.length > MAX_NAME) return "Keep the name to $MAX_NAME characters."
        if (Seed.categories.any { it.name.equals(name, ignoreCase = true) }) return "$name is a built-in category's name."
        val others = own.filter { it.id != except }
        if (parentId != null) {
            if (others.any { parentOf(it.id) == parentId && it.name.equals(name, ignoreCase = true) }) return "${name(parentId)} already has $name."
            if (others.any { parentOf(it.id) == null && it.name.equals(name, ignoreCase = true) }) return "$name is already a category of its own."
        } else if (others.any { it.name.equals(name, ignoreCase = true) }) return "$name is already one of your categories."
        return null
    }

    /** Adds a category: under [parentId] (a subcategory, its kind its parent's), or top-level of [kind] ("expense" or "income"). */
    fun add(name: String, parentId: Long?, kind: String = "expense", glyph: String? = null, hue: Int? = null): Edit {
        if (parentId != null && !canHoldChildren(parentId)) return Edit.Refused(if (own(parentId) != null || parentId in seedById) "${name(parentId)} cannot have subcategories." else "That category is gone.")
        if (parentId == null && kind != "expense" && kind != "income") return Edit.Refused("A category is money out or money in.")
        nameProblem(name, parentId, null)?.let { return Edit.Refused(it) }
        val id = maxOf(next, (own.maxOfOrNull { it.id } ?: 0) + 1, FIRST_ID)
        val k = parentId?.let(::kindOf) ?: kind
        return Edit.Done(copy(own = own + OwnCategory(id, name.trim(), k, parentId, glyph, hue), next = id + 1), id)
    }

    /** Renames one of the owner's categories. A built-in category keeps its name. */
    fun rename(id: Long, name: String): Edit {
        val c = own(id) ?: return Edit.Refused(if (id in seedById) "A built-in category keeps its name; you can change its mark and colour." else "That category is gone.")
        nameProblem(name, parentOf(id), id)?.let { return Edit.Refused(it) }
        return Edit.Done(copy(own = own.map { if (it.id == id) it.copy(name = name.trim()) else it }), id)
    }

    /** A new mark and colour: any category, built-in or the owner's. */
    fun restyle(id: Long, glyph: String?, hue: Int?): Edit {
        if (id in seedById) return Edit.Done(copy(looks = if (glyph == null && hue == null) looks - id else looks + (id to Look(glyph, hue))), id)
        if (own(id) == null) return Edit.Refused("That category is gone.")
        return Edit.Done(copy(own = own.map { if (it.id == id) it.copy(glyph = glyph, hue = hue) else it }), id)
    }

    /**
     * Where a delete of [id] sends its payments. A subcategory's go to its parent ([destination] is ignored). A top-level category needs
     * a [destination] of the same kind, not itself nor one of its subcategories: its own payments go there; its subcategories go with it
     * when the destination is top-level (merged into one of the same name there, if any), and are flattened into the destination when it
     * is a subcategory. Null when the delete is not allowed: built-in categories cannot be deleted.
     */
    fun removal(id: Long, destination: Long?): Removal? {
        val c = own(id) ?: return null
        parentOf(id)?.let { p -> return Removal(copy(own = own.filter { it.id != id }), mapOf(id to p)) }
        val to = destination ?: return null
        if (to == id || category(to) == null || parentOf(to) == id || kindOf(to) != kindOf(id)) return null
        val moves = LinkedHashMap<Long, Long>(); moves[id] = to
        val kept = ArrayList<OwnCategory>()
        val subs = children(id)
        val subIds = subs.map { it.id }.toSet()
        for (o in own) {
            if (o.id == id) continue
            if (o.id !in subIds) { kept += o; continue }
            if (parentOf(to) == null && canHoldChildren(to)) {
                val same = own.firstOrNull { it.id != o.id && parentOf(it.id) == to && it.name.equals(o.name, ignoreCase = true) }
                if (same != null) moves[o.id] = same.id else kept += o.copy(parentId = to, kind = kindOf(to)!!)
            } else moves[o.id] = to
        }
        // A destination that is itself a subcategory being moved is never possible: it would be one of [id]'s, refused above.
        return Removal(copy(own = kept, looks = looks - c.id), moves)
    }
}

/** The book as text, for the settings file. Damaged entries are dropped; the id counter never goes back below an id in use. */
object CategoryCodec {
    fun encode(b: CategoryBook): String = JSONObject().apply {
        put("v", 1); put("next", b.next)
        put("own", JSONArray().apply { b.own.forEach { c -> put(JSONObject().apply {
            put("id", c.id); put("name", c.name); put("kind", c.kind)
            c.parentId?.let { put("parent", it) }; c.glyph?.let { put("glyph", it) }; c.hue?.let { put("hue", it) }
        }) } })
        put("looks", JSONObject().apply { b.looks.forEach { (id, l) -> put(id.toString(), JSONObject().apply { l.glyph?.let { put("glyph", it) }; l.hue?.let { put("hue", it) } }) } })
    }.toString()

    fun decode(text: String?): CategoryBook {
        if (text.isNullOrBlank()) return CategoryBook()
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return CategoryBook()
        val seen = HashSet<Long>()
        val own = (o.optJSONArray("own") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { i ->
            val x = a.optJSONObject(i) ?: return@mapNotNull null
            val id = x.optLong("id", -1); val name = x.optString("name", "").trim()
            val kind = x.optString("kind", "expense").takeIf { it == "expense" || it == "income" } ?: "expense"
            if (id < CategoryBook.FIRST_ID || name.isEmpty() || !seen.add(id)) return@mapNotNull null
            OwnCategory(id, name.take(CategoryBook.MAX_NAME), kind, if (x.has("parent")) x.optLong("parent") else null,
                x.optString("glyph", "").ifEmpty { null }, if (x.has("hue")) x.optInt("hue") else null)
        } }
        val looks = (o.optJSONObject("looks") ?: JSONObject()).let { l -> l.keys().asSequence().mapNotNull { k ->
            val id = k.toLongOrNull()?.takeIf { it in Seed.categories.map { c -> c.id } } ?: return@mapNotNull null
            val x = l.optJSONObject(k) ?: return@mapNotNull null
            id to CategoryBook.Look(x.optString("glyph", "").ifEmpty { null }, if (x.has("hue")) x.optInt("hue") else null)
        }.toMap() }
        val next = maxOf(o.optLong("next", CategoryBook.FIRST_ID), (own.maxOfOrNull { it.id } ?: 0) + 1, CategoryBook.FIRST_ID)
        return CategoryBook(own, looks, next)
    }
}

/**
 * The owner's categories where they are kept, and the one rule by which a subcategory is counted inside its parent ([rollUp]).
 *
 * Kept like routines: in settings on this phone ([PREFS]), so they travel in a backup with the other things the owner added, come back
 * on a restore and go with "Delete all my data". The sample ledger keeps its own ([SAMPLE_PREFS]), so trying them on sample data never
 * touches real ones. The ledger's Category table holds the built-in list plus these (no parent column): the parent links live only
 * here, and every figure applies them through [rollUp] or [CategoryBook.rootOf].
 */
object Categories {
    const val PREFS = "passbook-categories"
    const val SAMPLE_PREFS = "passbook-categories-sample"
    private const val KEY = "book"

    /** The book in use, read once a page or the ledger build needs it. Empty (the built-in list only) until then. */
    val book = MutableStateFlow(CategoryBook())
    val current: CategoryBook get() = book.value

    fun prefsName(context: Context): String = if ((context.applicationContext as? app.passbook.PassbookApp)?.demo == true) SAMPLE_PREFS else PREFS
    private fun prefs(context: Context) = context.getSharedPreferences(prefsName(context), Context.MODE_PRIVATE)

    fun load(context: Context): CategoryBook = CategoryCodec.decode(prefs(context).getString(KEY, null)).also { book.value = it }

    fun save(context: Context, b: CategoryBook) {
        prefs(context).edit().putString(KEY, CategoryCodec.encode(b)).commit()
        book.value = b
    }

    // ---- the roll-up: one rule for every figure ----

    /** Spending netted in one cash-flow month for one category: payments positive, matched refunds negative. [count] counts payments. */
    data class Cell(val month: String?, val categoryId: Long?, val netMinor: Long, val count: Int)
    /** One part of a parent's split: its own payments ([own], "Other <parent>") or one subcategory's. */
    data class Part(val categoryId: Long?, val totalMinor: Long, val count: Int, val own: Boolean)
    /** One top-level category's figure, with its split when any subcategory of it has payments. */
    data class Line(val categoryId: Long?, val name: String?, val totalMinor: Long, val count: Int, val parts: List<Part> = emptyList())

    /**
     * Category totals for a period, as Home, the breakdown and the budget show them. A parent's figure nets all of its rows and its
     * subcategories' rows together in each month, and that month counts no less than nothing; months then add up. A subcategory's own
     * figure (in [Line.parts]) nets only its rows, the same way. With no subcategories this is exactly the per-category rule of
     * [HomeDao.breakdown], so moving payments into a subcategory never changes the parent's figure or the total. A category at nothing is
     * left out, as before; the largest comes first.
     */
    fun rollUp(cells: List<Cell>, book: CategoryBook): List<Line> {
        val byRoot = cells.groupBy { book.rootOf(it.categoryId) }
        return byRoot.map { (root, list) ->
            val total = list.groupBy { it.month }.values.sumOf { m -> maxOf(0L, m.sumOf { it.netMinor }) }
            val split = list.any { it.categoryId != root }
            val parts = if (!split) emptyList() else list.groupBy { it.categoryId }.map { (id, of) ->
                Part(id, of.groupBy { it.month }.values.sumOf { m -> maxOf(0L, m.sumOf { it.netMinor }) }, of.sumOf { it.count }, own = id == root)
            }.filter { it.totalMinor > 0 }.sortedWith(compareByDescending<Part> { it.own }.thenByDescending { it.totalMinor })
            Line(root, book.name(root), total, list.sumOf { it.count }, parts)
        }.filter { it.totalMinor > 0 }.sortedByDescending { it.totalMinor }
    }

    fun total(lines: List<Line>): Long = lines.sumOf { it.totalMinor }

    /** What one category's row on the Categories page shows: how many payments its amount is made of, and the amount. */
    data class Figure(val count: Int, val totalMinor: Long)

    /**
     * One category's figure, taken from the roll-up its amount comes from ([rollUp]), so the count and the amount are of the same
     * payments in the same period. A top-level category's take in its subcategories'; a subcategory's are its own. Null when the
     * roll-up holds nothing for it: nothing spent on it in the period, or not a spending category at all.
     */
    fun figure(lines: List<Line>, book: CategoryBook, id: Long): Figure? {
        val parent = book.parentOf(id)
        if (parent == null) return lines.firstOrNull { it.categoryId == id }?.let { Figure(it.count, it.totalMinor) }
        return lines.firstOrNull { it.categoryId == parent }?.parts?.firstOrNull { it.categoryId == id }?.let { Figure(it.count, it.totalMinor) }
    }

    /** What a part of a split is called: the subcategory's name, or "Other <parent>" for the parent's own payments. */
    fun partName(p: Part, book: CategoryBook): String = if (p.own) "Other ${book.name(p.categoryId) ?: "payments"}" else book.name(p.categoryId) ?: "Uncategorised"

    /**
     * Whether a parent's split adds up to its figure. It does unless, in some month, one part was refunded more than was spent on it while
     * another part was not: the parent then takes that refund off its whole, and the over-refunded part shows nothing.
     */
    fun splitAddsUp(l: Line): Boolean = l.parts.isEmpty() || l.parts.sumOf { it.totalMinor } == l.totalMinor
}

/**
 * What a change to the owner's categories does to the ledger, without a rebuild. Each step is one a full rebuild would also arrive at
 * (the rules and choices it rewrites are the ones a rebuild lays back), so the ledger after a change and after a rebuild are the same.
 * Run inside one database transaction.
 */
object CategoryLedger {
    /** The Category table made to hold the built-in list and exactly the owner's categories in [book], under their current names. */
    suspend fun sync(dao: PassbookDao, book: CategoryBook) {
        dao.clearOwnCategories()
        dao.insertCategories(book.rows().filter { book.isOwn(it.id) })
    }

    /**
     * A delete: every rule, one-off choice, typed-in transaction and ledger row on a moved id goes to where [r] sends it; then the
     * table loses the deleted categories. Afterwards no row points at a missing category, which is checked.
     */
    suspend fun remove(dao: PassbookDao, r: CategoryBook.Removal) {
        for ((from, to) in r.moves) { dao.moveRules(from, to); dao.moveTxns(from, to); dao.moveManual(from, to) }
        sync(dao, r.book)
        check(!dao.anyMissingCategory()) { "a row points at a deleted category" }
    }

    /** The owner's routines after a delete: one filing under a moved id files where its payments went; so does what each one filed before. */
    fun movedRoutines(routines: List<Routines.Routine>, filed: Map<Long, Routines.Prior>, moves: Map<Long, Long>): Pair<List<Routines.Routine>, Map<Long, Routines.Prior>> =
        routines.map { r -> moves[r.categoryId]?.let { r.copy(categoryId = it) } ?: r } to
            filed.mapValues { (_, p) -> p.categoryId?.let(moves::get)?.let { p.copy(categoryId = it) } ?: p }
}

/**
 * The owner's changes to their categories, on this phone: each is saved, then the ledger is brought in line at once by the same light
 * step a changed rule takes ([CategoryLedger]), never a Gmail sync. It waits for a sync that is running, then works in one database
 * transaction. Returns the reason in words when a change is refused.
 */
object CategoryActions {
    /** Loads the book and makes the Category table hold exactly it: cheap, and safe to run whenever a page that files payments opens. */
    suspend fun ensure(context: Context, db: PassbookDb) {
        val b = Categories.load(context)
        app.passbook.sync.SyncState.lock.withLock { db.withTransaction { CategoryLedger.sync(db.dao(), b) } }
    }

    private suspend fun commit(context: Context, db: PassbookDb, e: CategoryBook.Edit): CategoryBook.Edit {
        if (e !is CategoryBook.Edit.Done) return e
        app.passbook.sync.SyncState.lock.withLock {
            db.withTransaction { CategoryLedger.sync(db.dao(), e.book) }
            Categories.save(context, e.book)
        }
        return e
    }

    suspend fun add(context: Context, db: PassbookDb, name: String, parentId: Long?, kind: String = "expense", glyph: String? = null, hue: Int? = null): CategoryBook.Edit =
        commit(context, db, Categories.load(context).add(name, parentId, kind, glyph, hue))

    /** A new name; a top-level category's monthly limit, kept by name, follows it. */
    suspend fun rename(context: Context, db: PassbookDb, id: Long, name: String): CategoryBook.Edit {
        val b = Categories.load(context)
        val old = b.name(id); val top = b.parentOf(id) == null
        val e = commit(context, db, b.rename(id, name))
        if (e is CategoryBook.Edit.Done && top && old != null) app.passbook.ui.BudgetStore.rename(context, old, name.trim())
        return e
    }

    suspend fun restyle(context: Context, db: PassbookDb, id: Long, glyph: String?, hue: Int?): CategoryBook.Edit =
        commit(context, db, Categories.load(context).restyle(id, glyph, hue))

    /**
     * Deletes [id] ([CategoryBook.removal] says where everything goes). The owner's rules, one-off choices, typed-in transactions and
     * routines that named it name the destination instead, and the ledger's rows move with them. A deleted top-level category's limit goes.
     */
    suspend fun delete(context: Context, db: PassbookDb, id: Long, destination: Long?): CategoryBook.Removal? {
        val b = Categories.load(context)
        val r = b.removal(id, destination) ?: return null
        val name = b.name(id); val top = b.parentOf(id) == null
        app.passbook.sync.SyncState.lock.withLock {
            db.withTransaction { CategoryLedger.remove(db.dao(), r) }
            Categories.save(context, r.book)
            RoutineBook.moveCategories(context, r.moves)
        }
        if (top && name != null) app.passbook.ui.BudgetStore.set(context, name, null)
        return r
    }
}
