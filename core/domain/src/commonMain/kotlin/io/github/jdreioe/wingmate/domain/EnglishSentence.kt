package io.github.jdreioe.wingmate.domain

import io.github.jdreioe.wingmate.domain.obf.WordType
import io.github.jdreioe.wingmate.domain.obf.agreeVerb
import io.github.jdreioe.wingmate.domain.obf.countingPlural
import io.github.jdreioe.wingmate.domain.obf.englishPast
import io.github.jdreioe.wingmate.domain.obf.inflectedForms

/** Rebuilds one telegraphic English clause, or returns null if any word is unaccounted for. */
internal class EnglishSentence(private val supports: (String, String, String) -> Boolean) {
    private enum class Form { Base, Past, Ing }

    /** [tail] is the fixed rest of a phrase Button such as "go to bed". */
    private class Verb(val unit: SentenceUnit, val lemma: String, val form: Form, val tail: String = "") {
        fun write(verb: String) = listOf(unit.write(verb + tail))
    }

    private sealed interface Predicate {
        class State(val pieces: List<Piece>) : Predicate
        class Going(val place: List<Piece>) : Predicate
        class Action(val modal: SentenceUnit?, val verb: Verb, val rest: List<Piece>) : Predicate
    }

    fun clause(units: List<SentenceUnit>): Clause? {
        val frame = ClauseFrame(units, times, questions, polite)
        val body = frame.body
        val pieces = if (frame.question != null) {
            question(frame.question, body, frame.tense) ?: return null
        } else {
            val subject = subject(body) ?: return null
            val negation = body.take("not")
            statement(subject, negation, predicate(body) ?: return null, frame.tense) ?: return null
        }
        if (!body.isEmpty) return null
        val time = listOfNotNull(frame.time?.keep())
        val timeFirst = frame.timeFirst && frame.question == null
        return Clause(
            (if (timeFirst) time else emptyList()) + pieces + (if (timeFirst) emptyList() else time) +
                listOfNotNull(frame.politeness?.keep()),
            isQuestion = frame.question != null,
        )
    }

    private fun subject(body: UnitReader): Subject? {
        val first = body.peek() ?: return null
        if (first.key in pronouns) {
            val person = pronouns.getValue(first.key)
            val text = if (person == "i") "I" else if (first.isButton) first.text else first.key
            return Subject(listOf(body.next().write(text)), person)
        }
        if (first.key in possessives) {
            if (body.peek(1)?.isSingularNoun() != true) return null
            return Subject(listOf(body.next().keep(), body.next().keep()), "he")
        }
        return person(body)?.let { Subject(it, "he") }
    }

    /** People are named without an article: "Mom", but "my friend". */
    private fun person(body: UnitReader): List<Piece>? = when (body.peek()?.key) {
        in parents -> listOf(body.next().keep())
        in relations -> added("my") + body.next().keep()
        else -> null
    }

    private fun predicate(body: UnitReader): Predicate? {
        state(body)?.let { return Predicate.State(it) }
        val modal = body.takeIn(modals)
        val verb = verb(body)
        if (verb != null) {
            if (modal != null && verb.form != Form.Base) return null
            return Predicate.Action(modal, verb, complement(verb, body) ?: return null)
        }
        if (modal != null) return null
        return Predicate.Going(destination(body) ?: return null)
    }

    private fun state(body: UnitReader): List<Piece>? {
        val degree = if (body.remaining == 2) body.peek()?.takeIf { it.key in degrees } else null
        val adjective = body.peek(if (degree == null) 0 else 1) ?: return null
        if (body.remaining != (if (degree == null) 1 else 2) || !adjective.isState()) return null
        return List(body.remaining) { body.next().keep() }
    }

    private fun SentenceUnit.isState() = key in states ||
        (key !in notStates && isA(WordType.Descriptor) && (isButton || !isA(WordType.Verb)))

    /** [afterTo] settles words such as "rest", which are also nouns. */
    private fun verb(body: UnitReader, afterTo: Boolean = false): Verb? {
        val unit = body.peek() ?: return null
        val verb = when {
            unit.isButton && ' ' in unit.key -> {
                val head = unit.key.substringBefore(' ')
                if (head in commonVerbs) Verb(unit, head, Form.Base, unit.text.drop(head.length)) else null
            }
            unit.isButton -> if (!unit.isA(WordType.Verb)) null else {
                val lemma = unit.lemma
                when (unit.key) {
                    lemma, agreeVerb(lemma, "he", "en") -> Verb(unit, lemma, Form.Base)
                    englishPast(lemma, "he") -> Verb(unit, lemma, Form.Past)
                    else -> if (unit.key.endsWith("ing")) Verb(unit, lemma, Form.Ing) else null
                }
            }
            unit.key in typedForms -> typedForms.getValue(unit.key).let { (lemma, form) -> Verb(unit, lemma, form) }
            unit.isA(WordType.Verb) && (afterTo || (!unit.isA(WordType.Noun) && !unit.isA(WordType.Descriptor))) ->
                Verb(unit, unit.key, Form.Base)
            else -> null
        } ?: return null
        if (verb.lemma in auxiliaries) return null
        body.next()
        return verb
    }

    /** Everything the verb takes, including connecting words that were left out. */
    private fun complement(verb: Verb, body: UnitReader): List<Piece>? {
        if (body.isEmpty) return emptyList()
        if (verb.tail.isNotEmpty()) return companion(body)
        val lemma = verb.lemma
        if (lemma in motion) {
            if (lemma == "go" && body.peek()?.key?.endsWith("ing") == true && body.remaining == 1) return listOf(body.next().keep())
            return adverbs(body) ?: destination(body)
        }
        if (lemma in takesInfinitive) body.attempt { infinitive(body) }?.let { return it }
        // "I want mom come" and "help me eat" have a second person doing the action.
        if ((lemma == "want" || lemma == "help") && body.remaining >= 2) {
            val next = body.peek(1)
            if (next?.key == "to" || next?.key in clearInfinitives || next?.key == "help") {
                val person = if (body.peek()?.key in objectPronouns) listOf(body.next().keep()) else person(body) ?: return null
                return person + (infinitive(body, needsTo = lemma == "want") ?: return null)
            }
        }
        if (lemma in withPeople) body.attempt { companion(body) }?.let { return it }
        prepositions[lemma]?.let { link ->
            val given = body.take(link)
            val target = body.peek()
            val people = body.takeIf { target?.key in objectPronouns }?.let { listOf(it.next().keep()) } ?: person(body)
            val rest = people ?: nounPhrase(lemma, body, allowUnknown = false)?.takeIf { it.size > 1 || target?.isSingularNoun() != true } ?: return null
            return (given?.let { listOf(it.keep()) } ?: added(link)) + rest
        }
        adverbs(body)?.let { return it }
        val target = nounPhrase(lemma, body) ?: return null
        if (body.isEmpty) return target
        // "I want hospital dad" has no clear relationship between its two nouns.
        val more = adverbs(body) ?: if (lemma in stative) null else companion(body)
        return target + (more ?: return null)
    }

    private fun adverbs(body: UnitReader): List<Piece>? =
        if (body.remaining == 1 && body.peek()?.key in adverbs) listOf(body.next().keep()) else null

    private fun infinitive(body: UnitReader, needsTo: Boolean = true): List<Piece>? {
        val hasTo = body.peek()?.key == "to"
        val unit = body.peek(if (hasTo) 1 else 0) ?: return null
        // "I need help" and "I want a drink" are nouns even when the Button is marked as a verb.
        val helpsSomeone = unit.key == "help" && body.peek(if (hasTo) 2 else 1)?.key in objectPronouns
        val isVerb = helpsSomeone || unit.key in clearInfinitives || (unit.isButton && ' ' in unit.key) || supports("want", "to", unit.key) ||
            (unit.isA(WordType.Verb) && (hasTo || inflectedForms(unit.key, WordType.Noun, "en").isEmpty()))
        if (!isVerb) return null
        val to = if (hasTo) listOf(body.next().keep()) else if (needsTo) added("to") else emptyList()
        val verb = verb(body, afterTo = true)?.takeIf { it.form == Form.Base } ?: return null
        return to + verb.write(verb.lemma) + (complement(verb, body) ?: return null)
    }

    private fun destination(body: UnitReader): List<Piece>? {
        val hasTo = body.peek()?.key == "to"
        val hasThe = body.peek(if (hasTo) 1 else 0)?.key == "the"
        val noun = body.peek((if (hasTo) 1 else 0) + (if (hasThe) 1 else 0)) ?: return null
        if (noun.isButton && noun.part.screenWord?.type == WordType.Verb && noun.key != "sleep") return null
        val phrase = when (noun.key) {
            in barePlaces -> ""
            in placesWithTo -> "to"
            in placesWithThe -> "to the"
            else -> return null
        }
        if ((hasTo && phrase.isEmpty()) || (hasThe && phrase != "to the")) return null
        val pieces = buildList {
            if (hasTo) add(body.next().keep()) else if (phrase.isNotEmpty()) addAll(added("to"))
            if (hasThe) add(body.next().keep()) else if (phrase == "to the") addAll(added("the"))
            add(body.next().keep())
        }
        return if (body.isEmpty) pieces else pieces + (body.attempt { companion(body) } ?: adverbs(body) ?: return null)
    }

    private fun companion(body: UnitReader): List<Piece>? {
        val hasWith = body.peek()?.key == "with"
        val target = body.peek(if (hasWith) 1 else 0) ?: return null
        val known = target.key in parents || target.key in relations || target.key in possessives ||
            (hasWith && target.key in objectPronouns)
        if (!known) return null
        val with = if (hasWith) listOf(body.next().keep()) else added("with")
        val person = when (target.key) {
            in objectPronouns - possessives -> listOf(body.next().keep())
            in possessives -> {
                val noun = body.peek(1)
                // "with her" is complete. "with my" is not.
                if (noun?.isA(WordType.Noun) == true) listOf(body.next().keep(), body.next().keep())
                else if (target.key in objectPronouns && body.remaining == 1) listOf(body.next().keep()) else return null
            }
            else -> person(body)
        } ?: return null
        return with + person
    }

    private fun nounPhrase(lemma: String, body: UnitReader, allowUnknown: Boolean = true): List<Piece>? {
        val first = body.peek() ?: return null
        person(body)?.let { return it }
        if (first.key in objectPronouns && body.peek(1)?.isA(WordType.Noun) != true) return listOf(body.next().keep())
        val pieces = mutableListOf<Piece>()
        body.takeIn(determiners)?.let { pieces += it.keep() }
        val count = body.peek()?.takeIf { it.isPluralCount(counts) }?.also { pieces += body.next().keep() }
        while (body.remaining > 1 && body.peek()?.isA(WordType.Descriptor) == true && body.peek()?.key !in notStates &&
            (body.peek(1)?.isA(WordType.Noun) == true || body.peek(1)?.isA(WordType.Descriptor) == true)
        ) pieces += body.next().keep()
        val noun = body.peek() ?: return null
        when {
            noun.isA(WordType.Noun) -> {
                body.next()
                val plural = if (count != null && noun.key == noun.lemma) countingPlural(noun.text, "en") else null
                if (pieces.isEmpty()) {
                    articles.firstOrNull { supports(lemma, it, noun.key) }?.let { pieces += added(it) }
                }
                pieces += noun.write(plural ?: noun.text)
            }
            // A final word Wingmate does not know, such as a name or "ice cream", can stay as it is.
            allowUnknown && body.remaining == 1 && count == null && noun.key !in functionWords && !noun.isA(WordType.Verb) -> pieces += body.next().keep()
            else -> return null
        }
        return pieces
    }

    private fun be(person: String, tense: Tense) =
        if (tense == Tense.Past) englishPast("be", person)!! else agreeVerb("be", person, "en")

    private fun statement(subject: Subject, negation: SentenceUnit?, predicate: Predicate, tense: Tense): List<Piece>? {
        val not = listOfNotNull(negation?.keep())
        val person = subject.person
        val rest = when (predicate) {
            is Predicate.State ->
                if (tense == Tense.Future) added("will") + not + added("be") + predicate.pieces
                else added(be(person, tense)) + not + predicate.pieces
            // "I park" could be where someone is or wants to be. A time makes it a trip.
            is Predicate.Going -> when (tense) {
                Tense.Past -> (if (negation == null) added("went") else added("did") + not + added("go")) + predicate.place
                Tense.Future -> added(be(person, tense)) + not + added("going") + predicate.place
                Tense.Present -> return null
            }
            is Predicate.Action -> (action(person, not, predicate, tense) ?: return null) + predicate.rest
        }
        return subject.pieces + rest
    }

    private fun action(person: String, not: List<Piece>, action: Predicate.Action, tense: Tense): List<Piece>? {
        val verb = action.verb
        val present = agreeVerb(verb.lemma, person, "en")
        if (action.modal != null) {
            return if (tense == Tense.Past || not.isNotEmpty()) null
            else listOf(action.modal.keep()) + verb.write(verb.lemma)
        }
        return when (verb.form) {
            Form.Ing -> added(be(person, tense)) + not + verb.write(verb.unit.text)
            Form.Past -> when {
                tense == Tense.Future -> null
                not.isEmpty() -> verb.write(verb.unit.text)
                else -> added("did") + not + verb.write(verb.lemma)
            }
            Form.Base -> when {
                tense == Tense.Past && not.isEmpty() -> verb.write(englishPast(verb.lemma, person) ?: return null)
                tense == Tense.Past -> added("did") + not + verb.write(verb.lemma)
                tense == Tense.Future && verb.lemma !in stative -> added("will") + not + verb.write(verb.lemma)
                not.isEmpty() -> verb.write(present)
                else -> added(if (person == "he" || person == "it" || person == "she") "does" else "do") + not + verb.write(verb.lemma)
            }
        }
    }

    private fun question(word: SentenceUnit, body: UnitReader, tense: Tense): List<Piece>? {
        val ask = listOf(word.keep())
        val subject = subject(body)
        if (subject == null) {
            // "who come" asks for the subject itself.
            if (word.key != "who") return null
            val verb = verb(body)?.takeIf { it.form == Form.Base } ?: return null
            val rest = complement(verb, body) ?: return null
            return ask + when {
                tense == Tense.Past -> verb.write(englishPast(verb.lemma, "he") ?: return null)
                verb.lemma in stative -> verb.write(agreeVerb(verb.lemma, "he", "en"))
                else -> added("is") + verb.write(ing(verb.lemma) ?: return null)
            } + rest
        }
        val person = subject.person
        if (body.isEmpty) {
            val asksIdentity = word.key == "where" || word.key == "who" || (word.key == "how" && person != "i") ||
                (word.key == "what" && person == "it")
            if (!asksIdentity) return null
            return ask + if (tense == Tense.Future) added("will") + subject.pieces + added("be")
            else added(be(person, tense)) + subject.pieces
        }
        return when (val predicate = predicate(body) ?: return null) {
            is Predicate.State ->
                if (word.key != "why" || tense == Tense.Future) null
                else ask + added(be(person, tense)) + subject.pieces + predicate.pieces
            is Predicate.Going ->
                if (word.key != "when" || tense == Tense.Past) null
                else ask + added(be(person, tense)) + subject.pieces + added("going") + predicate.place
            is Predicate.Action -> {
                val verb = predicate.verb
                // What, who and where already stand in for the missing object or place.
                val gap = word.key != "when" && word.key != "why"
                val isOpen = predicate.rest.isEmpty() || (verb.lemma in takesInfinitive && predicate.rest.size == 2 &&
                    predicate.rest.first().text == "to")
                if (word.key == "how" || (gap && !isOpen) || (verb.lemma == "do" && word.key != "what")) return null
                ask + when {
                    predicate.modal != null ->
                        if (tense == Tense.Past) return null
                        else listOf(predicate.modal.keep()) + subject.pieces + verb.write(verb.lemma)
                    verb.form == Form.Ing -> added(be(person, tense)) + subject.pieces + verb.write(verb.unit.text)
                    tense == Tense.Past || verb.form == Form.Past -> added("did") + subject.pieces + verb.write(verb.lemma)
                    verb.lemma in stative ->
                        added(if (person == "he" || person == "she" || person == "it") "does" else "do") +
                            subject.pieces + verb.write(verb.lemma)
                    else -> added(be(person, tense)) + subject.pieces + verb.write(ing(verb.lemma) ?: return null)
                } + predicate.rest
            }
        }
    }

    private companion object {
        fun words(text: String) = text.split(' ').toSet()
        fun ing(lemma: String) = inflectedForms(lemma, WordType.Verb, "en").firstOrNull { it.endsWith("ing") }

        val times = mapOf(
            "yesterday" to Tense.Past, "last week" to Tense.Past, "last night" to Tense.Past,
            "tomorrow" to Tense.Future, "next week" to Tense.Future,
            "today" to Tense.Present, "now" to Tense.Present, "right now" to Tense.Present,
        )
        val questions = words("who what where when why how")
        val polite = setOf("please")
        val pronouns = mapOf(
            "i" to "i", "me" to "i", "you" to "you", "he" to "he", "she" to "she", "it" to "it",
            "this" to "it", "that" to "it", "we" to "we", "they" to "they",
        )
        val objectPronouns = words("me you him her it us them this that something everything")
        val possessives = words("my your his her our their")
        val parents = words("mom mommy mum mummy dad daddy grandma grandpa granny")
        val relations = words("friend brother sister uncle aunt cousin")
        val degrees = words("very really so too")
        val counts = words("two three four five six seven eight nine ten")
        val determiners = possessives + words("a an the some more this that")
        val articles = listOf("a", "the")
        val modals = words("can could will would should must")
        val auxiliaries = modals + words("be is am are was were may might")
        val states = words(
            "hungry thirsty tired happy sad sick scared ready cold hot angry bored busy excited worried sleepy " +
                "lonely confused nervous done finished asleep awake late"
        ) + setOf("in pain")
        /** Descriptors that compare, but do not say how the subject is. */
        val notStates = words("bad badly early far fast few free free hard just light little long low many more much near often on soon true well")
        val functionWords = questions + modals + words(
            "and or but because if than so to of at in on with without for from by about not no a an the very really yes i he she we they"
        )
        val adverbs = words("again too together outside inside here there alone upstairs downstairs more fast")
        val motion = words("go come walk run drive ride")
        val barePlaces = words("home outside inside upstairs downstairs there here")
        val placesWithTo = words("school work bed sleep church grandma grandpa mom dad kindergarten")
        val placesWithThe = words(
            "park zoo store shop beach bathroom toilet library playground doctor dentist hospital pool gym museum " +
                "supermarket pharmacy cinema mall farm forest bakery garden kitchen aquarium hairdresser"
        )
        val takesInfinitive = words("want need like love try")
        val withPeople = words("play dance")
        val prepositions = mapOf("talk" to "to", "listen" to "to", "look" to "at", "wait" to "for")
        val stative = words("want need like love have know think mean feel see hear live understand remember hate believe")
        val clearInfinitives = words(
            "go eat play sleep read see sit stand swim run jump dance sing draw cook leave listen talk wait come stay watch buy wash write make say"
        )
        val commonVerbs = clearInfinitives + stative + motion + takesInfinitive + words(
            "do have drink help look get give take say tell find open close stop work cry laugh use play"
        )
        /** Recognize the tense in typed text, unless the spelling could be another word. */
        val typedForms: Map<String, Pair<String, Form>> by lazy {
            buildMap {
                for (verb in commonVerbs) {
                    put(verb, verb to Form.Base)
                    put(agreeVerb(verb, "he", "en"), verb to Form.Base)
                    englishPast(verb, "he")?.takeIf { it != verb && inflectedForms(it, WordType.Verb, "en").isEmpty() }
                        ?.let { put(it, verb to Form.Past) }
                    ing(verb)?.let { put(it, verb to Form.Ing) }
                }
            }
        }
    }
}
