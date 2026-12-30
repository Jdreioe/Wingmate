package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.countingPlural
import io.github.jdreioe.wingmate.domain.obf.danishPast
import io.github.jdreioe.wingmate.domain.obf.agreeVerb
import io.github.jdreioe.wingmate.domain.obf.inflectedForms

/**
 * Rebuilds one telegraphic Danish clause, or returns null if any word is unaccounted for.
 * The finite verb always comes second: "I går var jeg i parken".
 */
internal class DanishSentence(private val supports: (String, String, String) -> Boolean) {
    /** [to] follows skal or vil, [by] follows a way of moving and [at] says where someone was. */
    private class Place(val to: String, val by: String = to, val at: String = to)

    /** The finite verb and everything after the subject and a possible "ikke". */
    private class Predicate(val finite: List<Piece>, val rest: List<Piece>, val negation: SentenceUnit?)

    fun clause(units: List<SentenceUnit>): Clause? {
        val frame = ClauseFrame(units, times, questions, polite)
        val body = frame.body
        val question = frame.question
        val subject = subject(body)
        // "hvem komme" asks for the subject itself.
        if (subject == null && question?.key != "hvem") return null
        val predicate = predicate(body, subject, question?.key, frame.tense) ?: return null
        if (!body.isEmpty) return null
        val time = listOfNotNull(frame.time?.keep())
        val front = if (question != null) listOf(question.keep()) else if (frame.timeFirst) time else emptyList()
        val who = subject?.pieces.orEmpty()
        val not = listOfNotNull(predicate.negation?.keep())
        val pieces = when {
            front.isEmpty() -> who + predicate.finite + not + predicate.rest
            else -> front + predicate.finite + who + not + predicate.rest
        }
        val timeLast = if (question != null || !frame.timeFirst) time else emptyList()
        return Clause(pieces + timeLast + listOfNotNull(frame.politeness?.keep()), isQuestion = question != null)
    }

    private fun subject(body: UnitReader): Subject? {
        val first = body.peek() ?: return null
        return when {
            first.key == "mig" -> Subject(listOf(body.next().write("jeg")), "jeg")
            first.key in pronouns -> Subject(listOf(body.next().let { it.write(if (it.isButton) it.text else it.key) }), first.key)
            first.key in possessives ->
                if (body.peek(1)?.isSingularNoun() != true) null
                else Subject(listOf(body.next().keep(), body.next().keep()), "han")
            else -> person(body)?.let { Subject(it, "han") }
        }
    }

    private fun person(body: UnitReader): List<Piece>? = when (body.peek()?.key) {
        in parents -> listOf(body.next().keep())
        in relations -> added("min") + body.next().keep()
        else -> null
    }

    private fun predicate(body: UnitReader, subject: Subject?, question: String?, tense: Tense): Predicate? {
        val early = body.take("ikke")
        val be = added(if (tense == Tense.Past) "var" else "er")
        if (body.isEmpty) {
            val identifies = question == "hvor" || (question == "hvem" && subject != null) || (question == "hvad" && subject?.person == "det")
            return if (identifies && early == null) Predicate(be, emptyList(), null) else null
        }
        if (subject != null && (question == null || question == "hvorfor")) {
            state(body, subject.person)?.let { return Predicate(be, it, early) }
        }
        val finite = body.peek()!!
        if (finite.key in modals) return modal(body, early, question, tense)
        if (finite.key == "brug" || finite.key == "har brug for") return need(body, early, question, tense)
        // On its own, "lide" would read as "suffer".
        if (finite.key == "lide") {
            if (question != null || tense == Tense.Past) return null
            return Predicate(added("kan"), listOf(body.next().keep()) + (complement("kan lide", "", body) ?: return null), early)
        }
        if (finite.key == "kan lide") {
            if (early != null || question != null || tense == Tense.Past) return null
            return Predicate(listOf(body.next().keep()), complement("kan lide", "", body) ?: return null, null)
        }
        verb(body)?.let { (verb, head, tail) ->
            val text = conjugate(head, tense) ?: return null
            if (tense != Tense.Past && verb.key == danishPast(head)) return Predicate(listOf(verb.keep()), rest(head, tail, body, question) ?: return null, early)
            if (tail.isNotEmpty() && (question != null || early != null || subject == null)) return null
            val negation = early ?: body.take("ikke")
            // "Jeg ser dig ikke" moves the negation after a pronoun.
            if (negation != null && body.peek()?.key in objectPronouns) return null
            return Predicate(listOf(verb.write(text + tail)), rest(head, tail, body, question) ?: return null, negation)
        }
        // "Jeg park" could be where someone is or wants to be. A time makes it a trip.
        if (question != null && question != "hvornår") return null
        if (tense == Tense.Present && question == null) return null
        val trip = destination(body) { if (tense == Tense.Past) it.at else it.to } ?: return null
        return Predicate(if (tense == Tense.Past) be else added("skal"), trip, early)
    }

    private fun rest(head: String, tail: String, body: UnitReader, question: String?): List<Piece>? {
        // What, who and where already stand in for the missing object or place.
        if (question == "hvad" || question == "hvor") {
            return if (!body.isEmpty) null else if (question == "hvor" && head in motion) added("hen") else emptyList()
        }
        return complement(head, tail, body)
    }

    private fun modal(body: UnitReader, early: SentenceUnit?, question: String?, tense: Tense): Predicate? {
        if (tense == Tense.Past) return null
        val modal = body.next()
        val negation = early ?: body.take("ikke")
        val gladly = listOfNotNull(body.take("gerne")?.keep())
        if (body.isEmpty) return Predicate(listOf(modal.keep()), gladly + (if (question == "hvor") added("hen") else emptyList()), negation)
        if (modal.key == "kan" && body.peek()?.key == "lide") {
            val like = body.next().keep()
            return Predicate(listOf(modal.keep()), gladly + like + (rest("kan lide", "", body, question) ?: return null), negation)
        }
        val verb = verb(body)
        val rest = when {
            verb != null -> {
                val (unit, head, tail) = verb
                if (unit.key != unit.lemma) return null
                listOf(unit.keep()) + (rest(head, tail, body, question) ?: return null)
            }
            question == "hvad" || question == "hvor" || question == "hvem" -> return null
            else -> (if (modal.key == "skal" || modal.key == "vil") body.attempt { destination(body) { it.to } } else null)
                ?: if (modal.key == "vil" && body.peek()?.key !in objectPronouns) added("have") + (nounPhrase(body, allowUnknown = false) ?: return null)
                else return null
        }
        return Predicate(listOf(modal.keep()), gladly + rest, negation)
    }

    /** "brug" stands for "har brug for". */
    private fun need(body: UnitReader, early: SentenceUnit?, question: String?, tense: Tense): Predicate? {
        if (question != null && question != "hvorfor" && question != "hvornår") return null
        val need = body.next()
        if (need.key != "brug" && (early != null || question != null || tense == Tense.Past)) return null
        val given = if (need.key == "brug") body.take("for") else null
        val article = body.peek()?.takeIf { it.isA(WordType.Noun) }?.let { noun ->
            listOf("en", "et").firstOrNull { supports("brug", "for", it) && supports("for", it, noun.key) }
        }
        val target = (article?.let { added(it) }.orEmpty()) + (nounPhrase(body, allowUnknown = true) ?: return null)
        if (need.key != "brug") return Predicate(listOf(need.keep()), target, null)
        val link = given?.let { listOf(it.keep()) } ?: added("for")
        return Predicate(added(if (tense == Tense.Past) "havde" else "har"), listOf(need.keep()) + link + target, early)
    }

    private fun conjugate(lemma: String, tense: Tense) =
        if (tense == Tense.Past) danishPast(lemma) else agreeVerb(lemma, "jeg", "da")

    private fun verb(body: UnitReader): Triple<SentenceUnit, String, String>? {
        val unit = body.peek() ?: return null
        val verb = when {
            unit.isButton && ' ' in unit.key -> {
                val head = unit.key.substringBefore(' ')
                if (head in commonVerbs) Triple(unit, head, unit.text.drop(head.length)) else null
            }
            unit.isButton -> if (unit.isA(WordType.Verb) && unit.key in setOf(unit.lemma, conjugate(unit.lemma, Tense.Present), danishPast(unit.lemma)))
                Triple(unit, unit.lemma, "") else null
            unit.key in typedForms -> Triple(unit, typedForms.getValue(unit.key), "")
            unit.isA(WordType.Verb) && !unit.isA(WordType.Noun) && !unit.isA(WordType.Descriptor) -> Triple(unit, unit.key, "")
            else -> null
        } ?: return null
        if (verb.second in auxiliaries) return null
        body.next()
        return verb
    }

    private fun complement(lemma: String, tail: String, body: UnitReader): List<Piece>? {
        if (body.isEmpty) return emptyList()
        if (tail.isNotEmpty()) return companion(body)
        if (lemma in motion) return adverbs(body) ?: destination(body) { it.by }
        if (lemma in takesInfinitive) {
            val hasAt = body.peek()?.key == "at"
            val unit = body.peek(if (hasAt) 1 else 0)
            if (unit?.isA(WordType.Verb) == true && (unit.isButton || unit.key in commonVerbs || !unit.isA(WordType.Noun))) {
                val at = if (hasAt) listOf(body.next().keep()) else added("at")
                val (verb, head, rest) = verb(body) ?: return null
                if (verb.key != verb.lemma) return null
                return at + verb.keep() + (complement(head, rest, body) ?: return null)
            }
        }
        if (lemma in withPeople) body.attempt { companion(body) }?.let { return it }
        prepositions[lemma]?.let { link ->
            val given = body.take(link)
            val target = body.peek()
            val people = body.takeIf { target?.key in objectPronouns }?.let { listOf(it.next().keep()) } ?: person(body)
            val rest = people ?: nounPhrase(body, allowUnknown = false)
                ?.takeIf { it.size > 1 || target?.isSingularNoun() != true || target.key in massNouns } ?: return null
            return (given?.let { listOf(it.keep()) } ?: added(link)) + rest
        }
        adverbs(body)?.let { return it }
        val target = nounPhrase(body, allowUnknown = true) ?: return null
        if (body.isEmpty) return target
        val more = adverbs(body) ?: if (lemma in sharedActivities) body.attempt { companion(body) } else null
        return target + (more ?: return null)
    }

    private fun adverbs(body: UnitReader): List<Piece>? =
        if (body.remaining == 1 && body.peek()?.key in adverbs) listOf(body.next().keep()) else null

    private fun companion(body: UnitReader): List<Piece>? {
        val given = body.take("med")
        val target = body.peek() ?: return null
        val person = when {
            given != null && target.key in objectPronouns -> listOf(body.next().keep())
            target.key in possessives && body.peek(1)?.isA(WordType.Noun) == true -> listOf(body.next().keep(), body.next().keep())
            else -> person(body)
        } ?: return null
        return (given?.let { listOf(it.keep()) } ?: added("med")) + person
    }

    private fun destination(body: UnitReader, choose: (Place) -> String): List<Piece>? {
        val hasLink = body.peek()?.key in placeLinks && body.remaining > 1
        val noun = body.peek(if (hasLink) 1 else 0) ?: return null
        if (noun.isButton && noun.part.screenWord?.type == WordType.Verb) return null
        val phrase = choose(places[noun.key] ?: return null)
        val link = phrase.substringBefore(' ', "")
        // Another preposition can change the meaning: "fra skole" is not "i skole".
        if (hasLink && body.peek()?.key != link) return null
        val given = if (hasLink) listOf(body.next().keep()) else if (link.isEmpty()) emptyList() else added(link)
        val place = given + body.next().write(phrase.substringAfter(' '))
        return if (body.isEmpty) place else place + (body.attempt { companion(body) } ?: adverbs(body) ?: return null)
    }

    private fun nounPhrase(body: UnitReader, allowUnknown: Boolean): List<Piece>? {
        val first = body.peek() ?: return null
        person(body)?.let { return it }
        if (first.key in objectPronouns) return listOf(body.next().keep())
        val pieces = mutableListOf<Piece>()
        body.takeIn(determiners)?.let { pieces += it.keep() }
        val count = body.peek()?.takeIf { it.isPluralCount(counts) }?.also { pieces += body.next().keep() }
        while (body.remaining > 1 && body.peek()?.isA(WordType.Descriptor) == true) {
            val adjective = body.next()
            pieces += if (count == null) adjective.keep() else adjective.write(pluralAdjectives[adjective.key] ?: return null)
        }
        val noun = body.peek() ?: return null
        when {
            noun.isA(WordType.Noun) -> {
                body.next()
                val plural = if (count != null && noun.key == noun.lemma) countingPlural(noun.text, "da") else null
                pieces += noun.write(plural ?: noun.text)
            }
            allowUnknown && body.remaining == 1 && count == null && noun.key !in functionWords && !noun.isA(WordType.Verb) -> pieces += body.next().keep()
            else -> return null
        }
        return pieces
    }

    /** Adjectives agree with their subject: "Jeg er sulten", but "Vi er sultne". */
    private fun state(body: UnitReader, person: String): List<Piece>? {
        val degree = if (body.remaining == 2) body.peek()?.takeIf { it.key in degrees } else null
        if (body.remaining != (if (degree == null) 1 else 2)) return null
        val adjective = body.peek(if (degree == null) 0 else 1)!!
        val key = adjective.key
        val isPlural = (person == "vi" || person == "de") && key in pluralStates.values
        val isState = isPlural || key in pluralStates || (key !in notStates && adjective.isA(WordType.Descriptor) &&
            (adjective.isButton || !adjective.isA(WordType.Verb)))
        if (!isState) return null
        val isNeuter = key.endsWith('t') && inflectedForms(key.dropLast(1), WordType.Descriptor, "da").isNotEmpty()
        val text = when (person) {
            "vi", "de" -> if (isPlural) adjective.text else pluralStates[key] ?: pluralAdjectives[key] ?: return null
            "det" -> if (key.endsWith('t')) adjective.text else return null
            else -> if (isNeuter) return null else adjective.text
        }
        return listOfNotNull(degree?.let { body.next().keep() }) + body.next().write(text)
    }

    private companion object {
        fun words(text: String) = text.split(' ').toSet()

        val times = mapOf(
            "i går" to Tense.Past, "sidste uge" to Tense.Past, "i morgen" to Tense.Future, "næste uge" to Tense.Future,
            "i dag" to Tense.Present, "nu" to Tense.Present, "lige nu" to Tense.Present,
        )
        val questions = words("hvem hvad hvor hvornår hvorfor")
        val polite = setOf("tak")
        // "i" is left out. It is far more often a preposition.
        val pronouns = words("jeg du han hun den det vi de man")
        val objectPronouns = words("mig dig ham hende den det os jer dem alt")
        val possessives = words("min mit mine din dit dine hans hendes vores deres")
        val parents = words("mor far mormor morfar farmor farfar bedstemor bedstefar")
        val relations = words("ven veninde bror søster onkel tante kusine fætter")
        val degrees = words("meget så for")
        val counts = words("to tre fire fem seks syv otte ni ti")
        val determiners = possessives + words("en et den det noget nogle lidt mere")
        val modals = words("skal vil kan må")
        val auxiliaries = modals + words("være er blive have kunne skulle ville måtte burde turde")
        val pluralStates = mapOf(
            "sulten" to "sultne", "tørstig" to "tørstige", "træt" to "trætte", "glad" to "glade", "vred" to "vrede",
            "syg" to "syge", "klar" to "klar", "bange" to "bange", "færdig" to "færdige", "trist" to "triste",
            "ked af det" to "kede af det", "forkølet" to "forkølede",
        )
        val pluralAdjectives = mapOf(
            "rød" to "røde", "grøn" to "grønne", "gul" to "gule", "blå" to "blå", "hvid" to "hvide", "sort" to "sorte",
            "stor" to "store", "lille" to "små", "ny" to "nye", "gammel" to "gamle", "god" to "gode", "sød" to "søde",
            "varm" to "varme", "kold" to "kolde",
        )
        /** "Jeg er varm" does not mean "jeg har det varmt". The others are not states. */
        val notStates = words("varm kold langt højt let mange tidligt få sikkert lang kort sort stille")
        val functionWords = questions + modals + words("og eller men fordi hvis at i på til fra med uden for af om ikke en et meget jeg du han hun vi ja nej")
        val adverbs = words("igen også sammen udenfor indenfor her der alene mere ude inde op ned")
        val motion = words("gå komme løbe køre cykle")
        val placeLinks = words("i på til hos")
        val places: Map<String, Place> = buildMap {
            fun add(noun: String, definite: String, place: Place) {
                put(noun, place)
                put(definite, place)
            }
            for (noun in listOf("hjem")) put(noun, Place("hjem", at = "hjemme"))
            for ((noun, phrase) in listOf(
                "skole" to "i skole", "seng" to "i seng", "arbejde" to "på arbejde", "børnehave" to "i børnehave",
                "kirke" to "i kirke", "museum" to "på museum", "restaurant" to "på restaurant", "ferie" to "på ferie", "bad" to "i bad", "zoo" to "i zoo",
            )) put(noun, Place(phrase))
            for ((noun, definite) in listOf(
                "park" to "parken", "butik" to "butikken", "supermarked" to "supermarkedet", "have" to "haven",
                "svømmehal" to "svømmehallen", "skov" to "skoven",
            )) add(noun, definite, Place("i $definite", by = "til $definite"))
            add("biograf", "biografen", Place("i biografen"))
            add("toilet", "toilettet", Place("på toilettet"))
            add("badeværelse", "badeværelset", Place("på badeværelset"))
            for ((noun, definite) in listOf(
                "legeplads" to "legepladsen", "hospital" to "hospitalet", "bibliotek" to "biblioteket", "strand" to "stranden", "apotek" to "apoteket",
            )) add(noun, definite, Place("på $definite", by = "til $definite"))
            for ((noun, definite) in listOf("læge" to "lægen", "tandlæge" to "tandlægen", "frisør" to "frisøren")) {
                add(noun, definite, Place("til $definite"))
            }
        }
        val takesInfinitive = setOf("elske", "prøve", "kan lide")
        val withPeople = words("lege danse")
        val sharedActivities = withPeople + words("spise drikke se læse lave høre")
        val prepositions = mapOf("snakke" to "med", "tale" to "med", "lytte" to "til", "vente" to "på", "kigge" to "på")
        val massNouns = words("musik")
        val commonVerbs = motion + withPeople + prepositions.keys + words(
            "spise drikke se læse sove lave hjælpe høre sidde stå synge svømme tegne købe elske prøve bruge få give tage arbejde bo"
        )
        val typedForms: Map<String, String> by lazy {
            buildMap {
                for (verb in commonVerbs) {
                    put(verb, verb)
                    for (form in listOf(agreeVerb(verb, "jeg", "da"), danishPast(verb))) {
                        // "så" and "lege" can also be other words.
                        if (form != null && inflectedForms(form, WordType.Verb, "da").isEmpty() && form !in setOf("så", "bad")) put(form, verb)
                    }
                }
            }
        }
    }
}
