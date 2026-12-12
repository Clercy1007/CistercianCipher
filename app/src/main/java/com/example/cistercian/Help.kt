package com.example.cistercian

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val HELP: List<Pair<String, String>> = listOf(
    "What This App Does" to
        "Turns a typed message, or a small file, into pictures made of Cistercian numerals, the medieval " +
        "single-stem number symbols, and turns those pictures back into the original. The app has 9,999 " +
        "distinct symbols: 9,743 common English words, plus 256 byte values used to spell out any word that is " +
        "not on the list and any other character, such as digits, punctuation and accented letters.\n\n" +
        "Everything happens on your phone. Nothing is sent anywhere, and no passphrase or key is stored.",

    "The Four Modes" to
        "Secure: the content is compressed, then encrypted with AES-256-GCM using a key made from your " +
        "passphrase (scrypt). The pictures look like random symbols. Error-correction symbols let the app " +
        "still read a chunk if a few symbols are smudged or misread.\n\n" +
        "Ultimate: the same idea with stronger protection. The key is made with Argon2id (128 MB of memory, " +
        "3 passes), so each passphrase guess costs an attacker far more. Content is padded to hide its " +
        "length, and error correction is stronger. It takes several seconds and about 128 MB of memory per " +
        "encode or decode.\n\n" +
        "Both Secure and Ultimate can also require a key card and can split the result into random shares " +
        "(see below). Visible words and Puzzle offer neither, and handle text only.\n\n" +
        "Visible words: each word gets its own symbol, so the picture can be read word-for-word by anyone with " +
        "the app. An optional passphrase shuffles which symbol means which word. This is a substitution code " +
        "that frequency analysis can break, so do not use it for anything sensitive. It has no error " +
        "correction, and a wrong passphrase gives gibberish instead of an error.\n\n" +
        "Puzzle: a character cipher. Every character is written as one of many different symbols, picked at " +
        "random each time, so the same letter looks different every time it appears. Common letters own more " +
        "symbols than rare ones, which makes every symbol show up about equally often and hides the usual " +
        "letter-frequency patterns. An optional passphrase decides which symbols belong to which character. " +
        "With no passphrase the picture is still scrambled, but anyone with the app can read it. It includes " +
        "error correction. It is a puzzle, not encryption: it has no integrity check, a wrong passphrase gives " +
        "gibberish, and a very long message could still give an expert enough to work with.\n\n" +
        "Choose the same mode when decoding that you used when encoding.",

    "Text or File" to
        "In Secure and Ultimate, choose Text to type or paste a message, or File to pick a file from your " +
        "phone, such as a .txt note. This saves opening the file to copy and paste.\n\n" +
        "The app compresses the file before encrypting it. Plain text is packed with the word list when that " +
        "round-trips exactly, otherwise with standard deflate compression. The filename is encrypted along " +
        "with the contents. When you decode, the app offers to save the file under its original name, and " +
        "shows a preview if it is text.\n\n" +
        "Files work best when small. Notes and written work compress to about a quarter of their size, but " +
        "photos, PDFs and zip files barely shrink and produce huge numbers of chunks.",

    "Encoding" to
        "1. Open the Encode tab and choose a mode.\n" +
        "2. Enter a passphrase twice. It is required in Secure and Ultimate, and optional in Visible words " +
        "and Puzzle. Use long random words or a generated passphrase (see Tools).\n" +
        "3. Optional, in Secure and Ultimate: tick \"Also require key card\" (see Key Card) and set Random " +
        "shares (see Random Shares).\n" +
        "4. Type your message, or choose File and pick a file.\n" +
        "5. Tap Encode. Use Prev and Next, or swipe the picture left or right, to preview the chunks one at " +
        "a time.\n" +
        "6. Save the chunks in the way that suits you (see Saving). Chunks are drawn and saved one at " +
        "a time, so long messages do not exhaust memory.",

    "Saving" to
        "Three ways to save, all into the same set of chunks:\n" +
        "- Save all chunk PNGs: one picture file per chunk, in Pictures/CistercianCipher.\n" +
        "- Save as ZIP: asks where to store one ZIP archive holding every chunk picture.\n" +
        "- Save as one PNG (sheet): puts the chunks in one picture, arranged in a grid that is as close to " +
        "square as possible, with any empty cells left white. With random shares on, you get one sheet per " +
        "share. A sheet holds at most 25 chunks, so longer sets are split into several similar-sized sheets.\n\n" +
        "Every chunk on a sheet has a clear white border around it, with a wide gap between neighbours, so the " +
        "sheet can be printed and the chunks cut apart. Cut along the middle of each gap.\n\n" +
        "A ZIP or a sheet only bundles the pictures. It adds no protection, because the security comes from " +
        "the encryption.",

    "Chunks" to
        "The picture is split into chunks. Each chunk is a grid of 10 columns by 10 rows with corner brackets, " +
        "plus a header column down the left side. The header column shows the chunk number, the total number " +
        "of chunks and the share count as numerals in its first three cells. The other seven cells repair the " +
        "header if up to three cells are misread.\n\n" +
        "You need every chunk to decode, but you can scan or add them in any order. You can print them, store " +
        "them in different places, or send them separately. Chunk images from earlier versions of the app " +
        "(header across the top) still decode.",

    "Decoding" to
        "1. Open the Decode tab and choose the same mode you used to encode.\n" +
        "2. If the message required a key card, load it first in Tools.\n" +
        "3. Add the chunks. \"Add chunk image(s), sheets or photos\" takes chunk pictures, combined sheets and " +
        "photos. \"Add chunks from a ZIP\" reads the chunk pictures inside a ZIP archive without extracting " +
        "it. You can mix both, add them in several batches, and use any order.\n" +
        "4. Enter the passphrase (leave it blank for Visible words or Puzzle messages that had none) and tap " +
        "Decode.\n" +
        "5. A text message appears on screen. For a file, tap \"Save file\" and choose where to store it.\n\n" +
        "If a chunk is missing, the app tells you which numbers are missing. Sheets must be the exact saved " +
        "PNG, not resized or photographed. Open files from decoding only if you trust where they came from.",

    "Random Shares" to
        "In Secure and Ultimate, Random shares splits the encrypted data into 2 to 6 shares. Every chunk then " +
        "looks like random noise on its own, and even all shares but one reveal nothing at all. All shares are " +
        "needed to decode. The total image size grows by the number of shares. Keep a backup copy of each " +
        "share in a separate place, because losing one share means losing the message for good.\n\n" +
        "Files are labelled \"share X of N, chunk Y of Z\" when you save them.",

    "Key Card" to
        "A key card is a random 256-bit secret, available in both Secure and Ultimate. It is drawn as a " +
        "triangle of 36 symbols: 1 symbol on the top row, 2 on the next, and so on down to 8 on the bottom " +
        "row, all centred. This makes it look quite different from the square message chunks. When you " +
        "require one, decoding needs both the passphrase and the key card.\n" +
        "- Tools tab: \"Create new key card\", then \"Save key card PNG\". Create it before encoding, because " +
        "the Also require key card option needs a card in memory.\n" +
        "- Store the card separately from your messages. If you lose it, messages that need it cannot be " +
        "decoded, and there is no way to recover them.\n" +
        "- The app keeps the card in memory only. After closing the app, use \"Load key card image or " +
        "photo\" to load it again. Photos of a printed card are straightened automatically.\n" +
        "- Ultimate messages tell the app that a card is needed. Secure messages do not, so a Secure message " +
        "that needs its card fails with the usual wrong passphrase message until the card is loaded.\n" +
        "- A loaded card does no harm to messages that did not use one.\n" +
        "- Key cards from earlier versions (square layout) still load.",

    "Passphrase Generator" to
        "Tools tab: choose 4 to 16 words and tap Generate. Each word adds about 13 bits of strength, so 8 " +
        "words gives about 106 bits. Write it down on paper. It is not saved anywhere and disappears when " +
        "the app closes.",

    "Size Limits" to
        "In Secure and Ultimate the compressed content must fit in 65,535 bytes. For typed text that is " +
        "roughly 29,000 words of ordinary English. A file can be up to 2 MB before compression, but must " +
        "compress to 65,535 bytes or less.\n\n" +
        "Each chunk holds about 140 bytes of content in Secure mode and about 110 in Ultimate. A 1,000-word " +
        "text takes about 16 chunks in Secure and 20 in Ultimate. A 5,000-word text takes about 80 and 100. " +
        "Shares multiply these counts. The app shows the chunk count after encoding.\n\n" +
        "Puzzle mode writes one symbol per character, so a chunk holds about 85 characters, and 1,000 " +
        "characters take about 12 chunks. Puzzle messages are limited to 20,000 bytes of text.",

    "Printing and Scanning" to
        "You can decode from the saved PNG files, or from printed copies that you scan or photograph. The app " +
        "straightens photos automatically and corrects rotation, tilt and uneven lighting.\n" +
        "- Take one picture per chunk, with the whole page in view and all four corner brackets visible. If " +
        "you printed a sheet, cut the chunks apart first and photograph them one by one.\n" +
        "- Use a plain background and even light, with no glare or shadows across the page.\n" +
        "- Print each chunk at least 13 to 16 cm wide, sharp and without \"fit to page\" blurring. A laser " +
        "printer works best. A sheet with several chunks across may need a larger paper size, or several " +
        "pages, to keep each chunk that big.\n" +
        "- Send PNG files as documents or files. Messaging apps that recompress pictures damage the symbols.",

    "Privacy and Safety" to
        "- Screenshots are blocked inside the app.\n" +
        "- Saved images appear in your gallery and may be backed up to the cloud. Move them to a safe place " +
        "if that matters to you.\n" +
        "- The strength of Secure and Ultimate depends on your passphrase. A short or guessable one can be " +
        "cracked, whatever the mode.\n" +
        "- Chunk counts and sizes are visible. They show roughly how long the content is.\n" +
        "- There is no recovery for a lost passphrase, key card or share.\n" +
        "- This app was written for personal use and has not been independently reviewed. For high-stakes " +
        "secrets, use a reviewed tool such as age or GPG.",

    "Troubleshooting" to
        "\"Wrong passphrase or damaged image\": check the mode, the passphrase, and whether the images are " +
        "clear and complete. If the message used a key card, load it in Tools and try again.\n\n" +
        "Gibberish in Visible words or Puzzle: the passphrase is wrong, or the message had none and you typed " +
        "one (or the other way round).\n\n" +
        "\"Missing chunk(s)\": add the numbered chunks it lists.\n\n" +
        "\"Different messages\": the images come from more than one message.\n\n" +
        "\"Could not find the four corner brackets\": retake the picture with the whole page in view, on a " +
        "plain background, in good light.\n\n" +
        "\"No readable chunk images found in that ZIP\": the ZIP holds no chunk pictures the app can read.\n\n" +
        "\"Needs its key card\": load the key card in Tools, then decode again (Ultimate messages only).\n\n" +
        "\"File too large\": the file does not compress to 65,535 bytes. Use a shorter or more compressible " +
        "file.\n\n" +
        "Memory error in Ultimate mode: close other apps and try again."
)

@Composable
fun HelpScreen(onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Cistercian Cipher Help", style = MaterialTheme.typography.headlineSmall)
        for ((title, body) in HELP) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 16.dp)
            )
            Text(body)
        }
        Button(onClick = onClose, modifier = Modifier.padding(top = 16.dp)) { Text("Close Help") }
    }
}
