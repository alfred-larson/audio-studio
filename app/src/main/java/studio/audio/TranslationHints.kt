package studio.audio

// The glossary is a list of possible senses, not a series of replacements.
// Pass only expressions present in the verse. A "bag" can still mean a bag.
private val meanings = listOf(
    "two left feet" to "не уметь танцевать, двигаться неуклюже",
    "an arm and a leg" to "баснословно дорого",
    "break a leg" to "перед выступлением так желают удачи — ни пуха ни пера",
    "get cold feet|got cold feet" to "струсить в последний момент",
    "pulling my leg|pull my leg" to "разыгрывать меня",
    "let it ring" to "не брать трубку",
    "give me a hand|lend a hand" to "помочь, выручить",
    "tables turn|tables turned" to "ситуация меняется в чью-то пользу",
    "hit the stage" to "выйти на сцену",
    "record deal" to "контракт с лейблом",
    "a record" to "если речь о суде или трудоустройстве — судимость, в музыке — пластинка",
    "pops|pop said" to "в обращении к отцу или его словах — батя, папа",
    "on read" to "прочитать сообщение и не ответить",
    "spill the beans|spilled the beans" to "проболтаться, всё выложить",
    "kick the bucket|kicked the bucket" to "сыграть в ящик, умереть",
    "take the fall|took the fall" to "взять вину на себя",
    "hit my line|hit me up" to "позвонить или написать мне",
    "ghosted" to "исчезнуть без объяснений, пропасть с радаров",
    "have my back|had my back" to "прикрыть, поддержать меня",
    "on a roll" to "дела пошли в гору, на волне успеха",
    "down bad" to "в отчаянии, влюбиться по уши",
    "no cap|no cappin" to "без вранья, отвечаю",
    "keep it a hundred|kept it a hundred|keep it 100|kept it 100" to "быть честным, говорить как есть",
    "turn(?:s|ed|ing|in'?)? (?:a (?:few|couple(?: of)?) )?heads" to "привлекать взгляды, люди оборачиваются вслед",
    "kick it" to "зависнуть, потусить вместе",
    "ten toes down|ten toes deep" to "твёрдо стоять на своём до конца",
    "my day one|my day-one" to "давний кореш, близкий друг с самого начала",
    "my day ones" to "близкие друзья с самого начала",
    "ride for me|ride or die" to "быть со мной до конца",
    "switch up|switched up" to "измениться, переметнуться, предать",
    "the pen" to "в контексте срока — тюрьма",
    "caught a case|catch a case" to "на него завели дело",
    "doin' time|doing time|did time" to "отбывать срок, сидеть",
    "on his books|on her books|on my books" to "в тюрьме — на счёт заключённого",
    "snitch" to "стукач, стучать",
    "the feds" to "федералы",
    "flipped" to "при допросе — пошёл на сделку со следствием, стал стучать",
    "opps" to "враги, противники с другого района",
    "my plug|our plug|call the plug|called the plug|hit the plug" to "в уличном сленге — поставщик, дилер",
    "want smoke|wants smoke|want the smoke" to "хотеть разборок",
    "beef with|got beef" to "конфликт, тёрки",
    "the block" to "район, квартал",
    "strapped" to "в уличном сленге — при оружии",
    "folded" to "сломался под давлением, раскололся",
    "kicks" to "если речь об обуви — кроссовки",
    "new whip|my whip" to "в сленге — тачка",
    "a bag|the bag" to "в контексте заработка или сделки — деньги, куш",
    "a stack|one stack" to "о деньгах — тысяча долларов",
    "on my head|on his head|on your head" to "если речь о награде — за чью-то голову",
    "racks" to "в рэпе о деньгах — пачки денег, тысячи долларов",
    "drip" to "в контексте моды — стиль, шмотки",
    "the hook" to "в музыке — хук, припев",
    "the label" to "в музыке — звукозаписывающий лейбл",
    "bars" to "в рэпе — строки, панчи, в тюрьме — решётка"
).map { (terms, sense) ->
    Regex("""\b(?:$terms)\b""") to sense
}

// These words mean something else in an ordinary conversation. Only add
// car-related senses if the surrounding verse supplies multiple clues.
private val driving = Regex("""\b(?:chevy|chevrolet|cadillac|benz|beemer|impala|whip|rims|paint|trunk|highway|freeway|interstate|cruisin|tires|wheels|lowrider|dashboard|coupe|convertible)\b""")
private val carTerms = listOf(
    "whip" to "тачка",
    "old skool|old school" to "о машине — классика, олдскульная тачка",
    "pimped" to "прокачанная, тюнингованная",
    "candy paint" to "переливающаяся краска кэнди",
    "clippin" to "о скорости — мчусь, гоню",
    "dippin" to "о вождении — лавировать в потоке, катить",
    "trunk" to "багажник с мощными сабвуферами",
    "top back|top down" to "с откинутым верхом",
    "pull up|pull out" to "подъехать или выехать на машине",
    "cruisin|cruising" to "катаюсь, рассекаю по городу",
    "strip" to "главная улица, где все тусуются"
).map { (terms, sense) -> Regex("""\b(?:$terms)\b""") to sense }

internal fun slangHints(rows: List<SourceLine>, language: String): String {
    if (language != "ru") return ""
    val verse = rows.joinToString("\n") { it.text }.lowercase().replace('’', '\'')
    val drivingVerse = driving.findAll(verse).map { it.value }.distinct().take(2).count() == 2
    val terms = if (drivingVerse) meanings + carTerms else meanings
    val matched = terms.mapNotNull { (pattern, sense) ->
        pattern.find(verse)?.let { "${it.value} = $sense" }
    }
    if (matched.isEmpty()) return ""
    val domain = if (drivingVerse) "\n4. 【注意】歌词有美国汽车文化的语境。结合具体场景，按叙述者的人称来翻译动词，注意口语中省略的主语。不要直接照抄词典原形，也不要添加原文没有的细节。" else ""
    return "\n3. 【注意】仅在符合上下文时，参考以下词义来翻译，注意变格和语法，普通词义不受影响，不要在译文中解释：\n" +
        matched.joinToString("\n") + domain
}

// US police slang is exceptionally prone to literal number translations even
// with a glossary. Resolve only police-specific expressions in a matching verse.
private val policeContext = Regex(
    """(?i)\b(?:feds|opps|snitch(?:es|ed)?|no cap|strapped|cops?|sirens?|the block|the hood|caught a case|on the run|stash)\b"""
)
private val policeNumber = Regex(
    """(?i)\b(?:twelve|12)(?=\s+(?:at (?:my|our|the|yo) door|on (?:my|our|yo|the) (?:ass|tail|block|heels)|pulled up|roll(?:in'?|ing) up|came knocking?)\b)"""
)

internal fun translationSource(rows: List<SourceLine>): String {
    val police = rows.any { policeContext.containsMatchIn(it.text) }
    return rows.mapIndexed { i, line ->
        // Only the translation input is disambiguated. Never edit the original.
        val text = if (police) policeNumber.replace(line.text, "the cops") else line.text
        "[${i + 1}] $text"
    }.joinToString("\n")
}
