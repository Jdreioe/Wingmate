package io.github.jdreioe.wingmate.infrastructure

/**
 * AAC selections and the wording Wingmate should offer.
 *
 * Buttons are separated by "|" and use the starter Screens' word types: n(oun), v(erb),
 * d(escriptor), p(ronoun), q(uestion), o(ther), s(ocial). A line without "|" is typed text.
 * "=> -" means the meaning is unclear or the wording is already fine, so Wingmate must stay quiet.
 * A verb Button directly after a pronoun already agrees when selected ("he" + "want" adds "wants").
 */
internal object TelegraphicCorpus {
    class Case(val selection: String, val expected: String?)

    private fun parse(text: String) = text.trimIndent().lines().filter { it.isNotBlank() }.map {
        val (selection, expected) = it.split("=>").map(String::trim)
        Case(selection, expected.takeIf { value -> value != "-" })
    }

    val english = parse("""
        me/p | hungry/d => I am hungry
        I/p | tired/d => I am tired
        I/p | very/d | thirsty/d => I am very thirsty
        mom/n | angry/d => Mom is angry
        we/p | ready/d => We are ready
        it/p | hot/d => It is hot
        yesterday/d | I/p | sick/d => Yesterday I was sick
        I/p | not/o | hungry/d => I am not hungry
        he/p | want/v | water/n => -
        dad/n | want/v | coffee/n => Dad wants coffee
        mom/n | want/v | ice cream/n => Mom wants ice cream
        I/p | want/v | go/v | park/n => I want to go to the park
        I/p | want/v | go/v | home/n => I want to go home
        I/p | want/v | go/v | school/n | friend/n => I want to go to school with my friend
        I/p | want/v | play/v => I want to play
        I/p | want/v | play/v | friend/n => I want to play with my friend
        I/p | want/v | eat/v | pizza/n => I want to eat pizza
        she/p | need/v | sleep/v => She needs to sleep
        I/p | not/o | want/v | go/v | school/n => I do not want to go to school
        he/p | not/o | like/v | milk/n => He does not like milk
        I/p | want/v | two/d | red/d | apple/n => I want two red apples
        yesterday/d | I/p | go/v | zoo/n => Yesterday I went to the zoo
        yesterday/d | I/p | park/n | friend/n => Yesterday I went to the park with my friend
        I/p | go/v | beach/n | yesterday/d => I went to the beach yesterday
        yesterday/d | I/p | not/o | sleep/v => Yesterday I did not sleep
        yesterday/d | mom/n | cry/v => Yesterday mom cried
        tomorrow/d | I/p | school/n => Tomorrow I am going to school
        tomorrow/d | we/p | go/v | library/n => Tomorrow we will go to the library
        tomorrow/d | grandma/n | come/v => Tomorrow grandma will come
        where/q | mom/n => Where is mom?
        mom/n | where/q => Where is mom?
        where/q | we/p | go/v => Where are we going?
        mom/n | come/v | when/q => When is mom coming?
        when/q | we/p | eat/v => When are we eating?
        when/q | we/p | home/n => When are we going home?
        what/q | you/p | want/v => What do you want?
        what/q | you/p | do/v => What are you doing?
        what/q | that/o => What is that?
        who/q | that/o => Who is that?
        who/q | come/v => Who is coming?
        why/q | you/p | sad/d => Why are you sad?
        what/q | you/p | do/v | yesterday/d => What did you do yesterday?
        dad/n | help/v | me/p => Dad helps me
        I/p | listen/v | music/n => I listen to music
        I/p | want/v | go to bed/v => I want to go to bed
        yesterday/d | we/p | go for a walk/v => Yesterday we went for a walk
        I/p | sad/d | because/o | mom/n | go/v => I am sad because mom goes
        I/p | tired/d | and/o | I/p | want/v | go/v | home/n => I am tired and I want to go home
        I/p | want/v | go/v | toilet/n | please/s => I want to go to the toilet please
        my/p | friend/n | sick/d => My friend is sick
        I/p | can/v | go/v | park/n => I can go to the park
        me hungry => I am hungry
        she want help me => She wants to help me
        I want mom help me => I want mom to help me
        where dad => Where is dad?
        yesterday i go park with friend => Yesterday I went to the park with my friend
        what you want eat => What do you want to eat?
        mom not happy => Mom is not happy
        they hungry but I not hungry => They are hungry but I am not hungry
        I eating => I am eating
        me want play outside => I want to play outside

        mom/n | hospital/n => -
        I/p | park/n => -
        tomorrow/d | school/n | no/s => -
        ball/n | dog/n => -
        want/v | go/v => -
        I/p | friend/n => -
        I/p | want/v | hospital/n | dad/n => -
        I/p | not/o => -
        not/o | mom/n | hungry/d => -
        no/s | I/p | hungry/d => -
        I/p | more/d => -
        I/p | far/d => -
        I/p | go/v | dinosaur/n => -
        tomorrow/d | I/p | not/o | yesterday/d => -
        I/p | need/v | help/v => -
        I/p | want/v | water/n => -
        I/p | go/v | home/n => -
        when/q | mom/n => -
        how/q | go/v | park/n => -
        yesterday/d | tomorrow/d | I/p | go/v => -
        eat/v | mom/n => -
        I/p | can/v | swim/v => -
        I am hungry => -
        Where is mom => -
        I do not know => -
        He is not here => -
        Mom said no => -
        I went to the park with my friend => -
        What time is it => -
        My friend likes me => -
        Can I go home => -
        I saw mom yesterday => -
        May I go => -
        I love you => -
        She will go to school tomorrow => -
        I felt sad => -
        You look nice today => -
        I want to rest now => -
        What you did was bad => -
        Mom and dad want coffee => -
    """)

    val danish = parse("""
        jeg/p | sulten/d => Jeg er sulten
        mig/p | træt/d => Jeg er træt
        vi/p | sulten/d => Vi er sultne
        mor/n | meget/d | glad/d => Mor er meget glad
        jeg/p | ked af det/d => Jeg er ked af det
        jeg/p | ikke/o | træt/d => Jeg er ikke træt
        i går/d | jeg/p | syg/d => I går var jeg syg
        jeg/p | spise/v | æble/n => -
        far/n | drikke/v | kaffe/n => Far drikker kaffe
        jeg/p | skal/v | skole/n => Jeg skal i skole
        jeg/p | vil/v | park/n => Jeg vil i parken
        jeg/p | skal/v | læge/n => Jeg skal til lægen
        jeg/p | vil/v | vand/n => Jeg vil have vand
        jeg/p | vil/v | lege/v | ven/n => Jeg vil lege med min ven
        jeg/p | kan lide/v | svømme/v => Jeg kan lide at svømme
        jeg/p | elske/v | danse/v => Jeg elsker at danse
        jeg/p | ikke/o | vil/v | sove/v => Jeg vil ikke sove
        jeg/p | ikke/o | spise/v | fisk/n => Jeg spiser ikke fisk
        i går/d | jeg/p | park/n => I går var jeg i parken
        i går/d | jeg/p | park/n | ven/n => I går var jeg i parken med min ven
        i går/d | vi/p | spise/v | pizza/n => I går spiste vi pizza
        jeg/p | sove/v | i går/d => Jeg sov i går
        i morgen/d | jeg/p | skole/n => I morgen skal jeg i skole
        i morgen/d | bedstemor/n | komme/v => I morgen kommer bedstemor
        i dag/d | jeg/p | glad/d => I dag er jeg glad
        hvor/q | mor/n => Hvor er mor?
        far/n | hvor/q => Hvor er far?
        hvornår/q | mor/n | komme/v => Hvornår kommer mor?
        mor/n | komme/v | hvornår/q => Hvornår kommer mor?
        hvornår/q | vi/p | spise/v => Hvornår spiser vi?
        hvornår/q | vi/p | hjem/n => Hvornår skal vi hjem?
        hvad/q | du/p | lave/v => Hvad laver du?
        hvad/q | du/p | vil/v | spise/v => Hvad vil du spise?
        hvad/q | det/p => Hvad er det?
        hvem/q | komme/v => Hvem kommer?
        hvorfor/q | du/p | ked af det/d => Hvorfor er du ked af det?
        hvor/q | vi/p | skal/v => Hvor skal vi hen?
        hvad/q | du/p | lave/v | i går/d => Hvad lavede du i går?
        jeg/p | lytte/v | musik/n => Jeg lytter til musik
        vi/p | køre/v | strand/n => Vi kører til stranden
        jeg/p | gå/v | hjem/n => -
        jeg/p | vil/v | to/d | rød/d | æble/n => Jeg vil have to røde æbler
        jeg/p | træt/d | og/o | jeg/p | vil/v | hjem/n => Jeg er træt og jeg vil hjem
        jeg brug hjælp => Jeg har brug for hjælp
        i går jeg gå i skole => I går gik jeg i skole
        mor ikke glad => Mor er ikke glad
        jeg ikke lide fisk => Jeg kan ikke lide fisk
        de trætte => De er trætte
        mor vil kaffe => Mor vil have kaffe
        hvor min ven => Hvor er min ven?

        mor/n | hospital/n => -
        jeg/p | park/n => -
        bold/n | hund/n => -
        jeg/p | ven/n => -
        jeg/p | ikke/o => -
        ikke/o | mor/n | sulten/d => -
        nej/s | jeg/p | sulten/d => -
        jeg/p | varm/d => -
        jeg/p | sjovt/d => -
        jeg/p | vil/v | spise/v => -
        jeg/p | kan/v | svømme/v => -
        jeg/p | vil/v | hjem/n => -
        hvornår/q | mor/n => -
        jeg/p | gå/v | dinosaur/n => -
        Jeg er sulten => -
        Hvor er mor => -
        I går var jeg i parken => -
        Jeg vil ikke hjem => -
        Jeg ved det ikke => -
        Hvad hedder du => -
        Hvor skal vi hen => -
        Jeg har det godt => -
        Kan du hjælpe mig => -
        Jeg har brug for hjælp => -
        Jeg har ondt i maven => -
        Det er sjovt => -
        Jeg elsker dig => -
        Han kom i går => -
        i går hjem => -
    """)
}
