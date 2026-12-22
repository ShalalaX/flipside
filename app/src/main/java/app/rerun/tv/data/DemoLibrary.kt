package app.rerun.tv.data

import android.net.Uri

/**
 * A built-in library of public-domain films, TV and commercials streamed from the
 * Internet Archive, so the app can be tried without a Jellyfin server.
 * Durations are the real file lengths reported by archive.org.
 */
object DemoLibrary {
    const val SERVER_ID = "demo"
    const val LIBRARY_ID = "classics"

    val server = ServerConfig(id = SERVER_ID, kind = ServerKind.DEMO, name = "Demo channels")
    val library = Library(SERVER_ID, LIBRARY_ID, "Public-domain classics", "mixed")

    private fun url(identifier: String, file: String) =
        "https://archive.org/download/$identifier/" + Uri.encode(file, "()_-.")

    private fun thumb(identifier: String) = "https://archive.org/services/img/$identifier"

    private var added = 1_700_000_000_000L
    private fun nextAdded(): Long { added += 86_400_000L; return added }

    private fun movie(
        identifier: String, file: String, title: String, year: Int, seconds: Int, rating: String,
        genres: List<String>, director: List<String>, cast: List<String>, studio: String,
        collections: List<String> = emptyList(), summary: String, height: Int = 480,
    ) = Media(
        id = "demo-$identifier", serverId = SERVER_ID, libraryId = LIBRARY_ID, type = MediaType.MOVIE,
        title = title, year = year, durationMs = seconds * 1000L, rating = rating, genres = genres,
        directors = director, actors = cast, studios = listOf(studio), collections = collections,
        summary = summary, imageUrl = thumb(identifier), addedAt = nextAdded(), height = height,
        streamUrl = url(identifier, file),
    )

    private class Show(
        val id: String, val title: String, val year: Int, val rating: String, val genres: List<String>,
        val cast: List<String>, val studio: String, val identifier: String, val summary: String,
        val collections: List<String> = emptyList(), val height: Int = 480,
    )

    private fun episodes(show: Show, eps: List<Triple<String, String, Int>>, season: Int? = null, numbered: Boolean = false) =
        eps.mapIndexed { i, (file, title, seconds) ->
            Media(
                id = "demo-${show.id}-$i", serverId = SERVER_ID, libraryId = LIBRARY_ID, type = MediaType.EPISODE,
                title = title, showTitle = show.title, showId = "demo-${show.id}",
                season = season, episode = if (numbered) i + 1 else null, order = i,
                year = show.year, durationMs = seconds * 1000L, rating = show.rating, genres = show.genres,
                actors = show.cast, studios = listOf(show.studio), collections = show.collections,
                summary = show.summary, imageUrl = thumb(show.identifier), addedAt = nextAdded(),
                height = show.height, streamUrl = url(show.identifier, file),
            )
        }

    private fun commercial(identifier: String, file: String, title: String, seconds: Int) = Media(
        id = "demo-ad-$identifier", serverId = SERVER_ID, libraryId = LIBRARY_ID, type = MediaType.MOVIE,
        title = title, durationMs = seconds * 1000L, rating = "TV-G", genres = listOf("Commercial"),
        summary = "A vintage television commercial.", imageUrl = thumb(identifier), addedAt = 0,
        streamUrl = url(identifier, file),
    )

    val items: List<Media> by lazy { buildItems() }

    private fun buildItems(): List<Media> {
        added = 1_700_000_000_000L
        val films = listOf(
            movie("his_girl_friday", "his_girl_friday.mp4", "His Girl Friday", 1940, 5504, "TV-PG",
                listOf("Comedy", "Romance"), listOf("Howard Hawks"), listOf("Cary Grant", "Rosalind Russell", "Ralph Bellamy"),
                "Columbia Pictures", listOf("Whodunits & Wisecracks"),
                "A newspaper editor schemes to keep his ex-wife, his best reporter, from remarrying by sending her after one last story."),
            movie("house_on_haunted_hill_ipod", "house_on_haunted_hill.mp4", "House on Haunted Hill", 1959, 4483, "TV-PG",
                listOf("Horror", "Mystery"), listOf("William Castle"), listOf("Vincent Price", "Carol Ohmart", "Richard Long"),
                "Allied Artists", listOf("Whodunits & Wisecracks", "Creature Feature"),
                "An eccentric millionaire offers five strangers a fortune to spend the night in a haunted house."),
            movie("ThePhantomoftheOpera", "Phantom_of_the_Opera_512kb.mp4", "The Phantom of the Opera", 1925, 6388, "TV-PG",
                listOf("Horror", "Drama"), listOf("Rupert Julian"), listOf("Lon Chaney", "Mary Philbin", "Norman Kerry"),
                "Universal Pictures", listOf("Silent Era", "Creature Feature"),
                "A masked figure haunting the Paris Opera House falls for a young soprano.", height = 240),
            movie("gullivers_travels1939", "gullivers_travels1939.mp4", "Gulliver's Travels", 1939, 4359, "TV-G",
                listOf("Animation", "Family", "Fantasy"), listOf("Dave Fleischer"), listOf("Lanny Ross", "Jessica Dragonette", "Pinto Colvig"),
                "Fleischer Studios", listOf("Saturday Matinee"),
                "A shipwrecked sailor washes up in Lilliput, a land of tiny people on the brink of war over a wedding song."),
            movie("lost_world", "lost_world.mp4", "The Lost World", 1925, 4085, "TV-G",
                listOf("Adventure", "Science Fiction"), listOf("Harry O. Hoyt"), listOf("Bessie Love", "Lewis Stone", "Wallace Beery"),
                "First National Pictures", listOf("Silent Era", "Creature Feature"),
                "An expedition to the Amazon finds a plateau where dinosaurs still roam."),
            movie("DasKabinettdesDoktorCaligariTheCabinetofDrCaligari", "The_Cabinet_of_Dr._Caligari_512kb.mp4",
                "The Cabinet of Dr. Caligari", 1920, 3061, "TV-PG",
                listOf("Horror", "Mystery"), listOf("Robert Wiene"), listOf("Werner Krauss", "Conrad Veidt", "Lil Dagover"),
                "Decla-Bioscop", listOf("Silent Era"),
                "A sinister hypnotist and his sleepwalking servant arrive at a village fair, and a string of murders follows.", height = 240),
            movie("JungleBook", "Jungle_Book.mp4", "Jungle Book", 1942, 6294, "TV-G",
                listOf("Adventure", "Family"), listOf("Zoltan Korda"), listOf("Sabu", "Joseph Calleia", "John Qualen"),
                "Alexander Korda Films", listOf("Saturday Matinee"),
                "Mowgli, raised by wolves, returns to his village and must face greedy men and the tiger Shere Khan."),
            movie("TheStranger_0", "The_Stranger.mp4", "The Stranger", 1946, 5472, "TV-PG",
                listOf("Thriller", "Crime"), listOf("Orson Welles"), listOf("Edward G. Robinson", "Loretta Young", "Orson Welles"),
                "International Pictures", listOf("Whodunits & Wisecracks"),
                "A war-crimes investigator tracks a fugitive to a quiet Connecticut town, where he's living under a new name."),
            movie("dressed_to_kill", "dressed_to_kill.mp4", "Dressed to Kill", 1946, 4290, "TV-PG",
                listOf("Mystery", "Crime"), listOf("Roy William Neill"), listOf("Basil Rathbone", "Nigel Bruce", "Patricia Morison"),
                "Universal Pictures", listOf("Whodunits & Wisecracks"),
                "Sherlock Holmes traces a secret hidden in three identical music boxes."),
            movie("suddenly", "suddenly.mp4", "Suddenly", 1954, 4533, "TV-PG",
                listOf("Thriller", "Crime"), listOf("Lewis Allen"), listOf("Frank Sinatra", "Sterling Hayden", "James Gleason"),
                "Libra Productions", emptyList(),
                "Hired gunmen take over a family's house overlooking the train station where the President is due to arrive."),
            movie("Killers_from_space", "Killers_from_space.mp4", "Killers from Space", 1954, 4254, "TV-PG",
                listOf("Science Fiction"), listOf("W. Lee Wilder"), listOf("Peter Graves", "James Seay", "Barbara Bestar"),
                "Planet Filmplays", listOf("Creature Feature", "Saturday Matinee"),
                "A scientist survives a plane crash near an atomic test site with no memory of what happened, and strange new orders."),
            movie("my_favorite_brunette", "my_favorite_brunette.mp4", "My Favorite Brunette", 1947, 5212, "TV-PG",
                listOf("Comedy", "Mystery"), listOf("Elliott Nugent"), listOf("Bob Hope", "Dorothy Lamour", "Peter Lorre"),
                "Paramount Pictures", listOf("Whodunits & Wisecracks"),
                "A baby photographer is mistaken for a private eye and stumbles into a kidnapping plot."),
            movie("Sita_Sings_the_Blues", "Sita_Sings_the_Blues_480p_2150kbps.mp4", "Sita Sings the Blues", 2008, 4891, "TV-PG",
                listOf("Animation", "Comedy", "Music"), listOf("Nina Paley"), listOf("Annette Hanshaw", "Reena Shah", "Aseem Chhabra"),
                "Nina Paley", emptyList(),
                "The Ramayana retold through 1920s jazz songs, alongside a modern-day breakup."),
            movie("TheGeneral_201312", "The-General-v2.mp4", "The General", 1926, 4714, "TV-G",
                listOf("Comedy", "Action", "Adventure"), listOf("Clyde Bruckman", "Buster Keaton"), listOf("Buster Keaton", "Marion Mack", "Glen Cavender"),
                "United Artists", listOf("Silent Era"),
                "A Southern railroad engineer chases down his stolen locomotive, and the girl he loves, across enemy lines."),
            movie("night_of_the_living_dead_dvd", "Night.mp4", "Night of the Living Dead", 1968, 5731, "TV-14",
                listOf("Horror"), listOf("George A. Romero"), listOf("Duane Jones", "Judith O'Dea", "Karl Hardman"),
                "Image Ten", listOf("Creature Feature"),
                "Strangers barricade themselves in a farmhouse as the dead rise and surround them."),
        )

        val sherlock = Show("sherlock", "Sherlock Holmes", 1954, "TV-PG", listOf("Mystery", "Crime"),
            listOf("Ronald Howard", "H. Marion Crawford", "Archie Duncan"), "Guild Films", "SherlockHolmes1954",
            "The great detective and Dr. Watson take on the cases Scotland Yard can't crack.", height = 360)
        val sherlockEps = listOf(
            "Sherlock Holmes 01 The Case of the Cunningham Heritage.mp4" to 1629,
            "Sherlock Holmes 02 The Case Of Lady Beryl.mp4" to 1613,
            "Sherlock Holmes 03 The Case of the Pennsylvania Gun.mp4" to 1594,
            "Sherlock Holmes 04 The Case Of The Texas Cowgirl.mp4" to 1622,
            "Sherlock Holmes 05 The Case Of The Belligerent Ghost.mp4" to 1604,
            "Sherlock Holmes 06 The Case Of The Shy Ballerina.mp4" to 1562,
            "Sherlock Holmes 07 The Case Of The Winthrop Legend.mp4" to 1614,
            "Sherlock Holmes 08 The Case Of The Blind Man's Bluff.mp4" to 1597,
            "Sherlock Holmes 09 The Case Of Harry Crocker.mp4" to 1566,
            "Sherlock Holmes 10 Mother Hubbard.mp4" to 1590,
            "Sherlock Holmes 11 Red Headed League.mp4" to 1612,
            "Sherlock Holmes 12 Shoeless Engineer.mp4" to 1592,
            "Sherlock Holmes 13 Split Ticket.mp4" to 1599,
            "Sherlock Holmes 14 French Interpreter.mp4" to 1609,
            "Sherlock Holmes 15 Singing Violin.mp4" to 1594,
            "Sherlock Holmes 16 The Case Of The Greystone Insription.mp4" to 1605,
            "Sherlock Holmes 17 The Case Of The Laughing Mummy.mp4" to 1605,
            "Sherlock Holmes 18 The Case Of The Thistle Killer.mp4" to 1589,
            "Sherlock Holmes 19 The Case Of The Vanished Detective.mp4" to 1596,
            "Sherlock Holmes 20 The Case Of The Careless Suffragette.mp4" to 1602,
            "Sherlock Holmes 21 The Case Of The Reluctant Carpenter.mp4" to 1606,
            "Sherlock Holmes 22 The Case Of The Deadly Prophecy.mp4" to 1596,
            "Sherlock Holmes 23 The Case Of The Deadly Pudding.mp4" to 1597,
            "Sherlock Holmes 24 The Case Of The Night Train Riddle.mp4" to 1607,
            "Sherlock Holmes 25 The Case Of The Violent Suitor.mp4" to 1618,
            "Sherlock Holmes 26 The Case Of The Baker Street Nursemaids.mp4" to 1587,
            "Sherlock Holmes 27 The Case Of The Perfect Husband.mp4" to 1594,
            "Sherlock Holmes 28 The Case Of The Jolly Hangman.mp4" to 1612,
            "Sherlock Holmes 29 The Case Of The Impostor Mystery.mp4" to 1597,
            "Sherlock Holmes 30 The Case Of The Eiffel Tower.mp4" to 1590,
            "Sherlock Holmes 31 The Case Of The Exhumed Client.mp4" to 1607,
            "Sherlock Holmes 32 The Case Of The Impromptu Performance.mp4" to 1604,
            "Sherlock Holmes 33 The Case of the Baker Street Bachelors.mp4" to 1606,
            "Sherlock Holmes 34 The Case of the Royal Murder.mp4" to 1608,
            "Sherlock Holmes 35 The Case of the Haunted Gainsborough.mp4" to 1600,
            "Sherlock Holmes 36 The Case of the Neurotic Detective.mp4" to 1606,
            "Sherlock Holmes 37 The Case of the Unlucky Gambler.mp4" to 1600,
            "Sherlock Holmes 38 The Case of the Diamond Tooth.mp4" to 1530,
            "Sherlock Holmes 39 The Case of the Tyrant's Daughter.mp4" to 1619,
        ).map { (file, secs) ->
            val raw = file.removePrefix("Sherlock Holmes ").drop(3).removeSuffix(".mp4").replace("Insription", "Inscription")
            val title = when {
                raw.startsWith("The Case", true) -> "The Case of the " + raw.drop("The Case of the ".length)
                raw == "Red Headed League" -> "The Red-Headed League"
                else -> "The Case of the $raw"
            }
            Triple(file, title, secs)
        }

        val hillbillies = Show("hillbillies", "The Beverly Hillbillies", 1962, "TV-G", listOf("Comedy"),
            listOf("Buddy Ebsen", "Irene Ryan", "Donna Douglas", "Max Baer Jr."), "CBS", "The_Beverly_Hillbillies",
            "A backwoods family strikes oil and moves to a mansion in Beverly Hills.", height = 240)
        val vanDyke = Show("vandyke", "The Dick Van Dyke Show", 1961, "TV-G", listOf("Comedy"),
            listOf("Dick Van Dyke", "Mary Tyler Moore", "Rose Marie", "Morey Amsterdam"), "CBS", "The_Dick_van_Dyke_Show",
            "Comedy writer Rob Petrie juggles the office and home life in New Rochelle.", height = 240)
        val superman = Show("superman", "Superman", 1941, "TV-G", listOf("Animation", "Action"),
            listOf("Bud Collyer", "Joan Alexander"), "Fleischer Studios", "Superman_cartoons",
            "The Man of Steel takes on mad scientists, robots and runaway trains in the classic Technicolor shorts.",
            collections = listOf("Saturday Matinee"))
        val stooges = Show("stooges", "The Three Stooges", 1936, "TV-G", listOf("Comedy"),
            listOf("Moe Howard", "Larry Fine", "Curly Howard", "Shemp Howard"), "Columbia Pictures", "3stooges",
            "Moe, Larry and company slap, poke and bonk their way through trouble.")

        return films +
            episodes(sherlock, sherlockEps, season = 1, numbered = true) +
            episodes(hillbillies, listOf(
                Triple("The_Clampets_Strike_Oil.mp4", "The Clampetts Strike Oil", 1544),
                Triple("Getting_Settled.mp4", "Getting Settled", 1533),
                Triple("GRANNYS_GARDEN.mp4", "Granny's Garden", 1520),
            )) +
            episodes(vanDyke, listOf(
                Triple("A_MANS_TEETH_ARE_NOT_HIS_OWN.mp4", "A Man's Teeth Are Not His Own", 1523),
                Triple("GIVE_ME_YOUR_WALLS.mp4", "Give Me Your Walls", 1495),
                Triple("HUSTLING_THE_HUSTLER.mp4", "Hustling the Hustler", 1516),
            )) +
            episodes(superman, listOf(
                Triple("superman_(1941).mp4", "The Mad Scientist", 620),
                Triple("Superman_Mechanical-Monsters.mp4", "The Mechanical Monsters", 610),
                Triple("superman-billion_dollar_limited.mp4", "Billion Dollar Limited", 505),
                Triple("The_Arctic_Giant_(1942).mp4", "The Arctic Giant", 507),
                Triple("The_Bulleteers_(1942).mp4", "The Bulleteers", 475),
                Triple("The_Magnetic_Telescope_(1942).mp4", "The Magnetic Telescope", 460),
                Triple("superman_electric_earthquake.mp4", "Electric Earthquake", 522),
                Triple("Volcano_(1942).mp4", "Volcano", 465),
            ), numbered = true) +
            episodes(stooges, listOf(
                Triple("3stooges_NewDisorder2.mp4", "Disorder in the Court", 994),
                Triple("3stooges_NewGroom.mp4", "Brideless Groom", 996),
                Triple("3stooges_NewApants2.mp4", "Sing a Song of Six Pants", 1014),
                Triple("3stooges_NewMalice1.mp4", "Malice in the Palace", 939),
            )) +
            listOf(
                commercial("FolgersCoffe", "FolgersCoffe.mp4", "Folgers Coffee", 60),
                commercial("FolgersCoffe_2", "FolgersCoffe_2.mp4", "Folgers Coffee", 59),
                commercial("kodak_instamatic", "kodak_instamatic.mp4", "Kodak Instamatic", 60),
                commercial("swing_wing", "swing_wing.mp4", "Swing Wing", 60),
                commercial("ideal_dolls_3", "ideal_dolls_3.mp4", "Ideal Dolls", 60),
                commercial("chevrolet", "chevrolet.mp4", "Chevrolet", 61),
                commercial("KelloggsSugarFrostedFlakesCereal1976", "Kellogg's Sugar Frosted Flakes Cereal (1976).mp4", "Sugar Frosted Flakes", 30),
            )
    }
}
