package com.example.cistercian

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val JOURNAL_HELP: List<Pair<String, String>> = listOf(
    "Getting Started" to
        "Cistercian Journal keeps a diary in which every entry is turned into pictures made of Cistercian numerals, " +
        "the medieval single-stem number symbols. Only the pictures are saved. Everything happens on your phone, and " +
        "nothing is sent anywhere.\n\n" +
        "First run: touch the shield on the cover and set the app passphrase. Then open Tools and choose a journal " +
        "folder. After that you can add entries.",

    "The Cover and App Passphrase" to
        "Touch the shield and enter the app passphrase to open the journal. It only locks the app. Each entry has its own " +
        "passphrase. You can change the app passphrase in Tools. If you forget it, the only way back in is to clear the " +
        "app's data in Android settings, which resets the lock but does not touch your saved folder.\n\n" +
        "The journal locks again, and forgets any remembered passphrase and key card, whenever you press Lock, leave " +
        "the app, or close it. Three wrong tries in a row add a growing delay.",

    "The Calendar" to
        "Days with entries are filled in, with a small number when there are several. Touch a day to see its entries. " +
        "Use the arrows to change month, or the arrows beside the date below to step one day at a time. " +
        "The calendar folds away by itself when you pick a day, add an entry or open one, giving the entry frame the whole screen; tap Show calendar to bring it back. Each part of the screen is a frame, and only the frames scroll, never the page. Tools, Lock and Exit are " +
        "in the bar above the calendar.",

    "Auto-lock" to
        "Tools, then General, sets how long the journal stays open after you leave the app: immediately, or after 30 seconds, " +
        "1 minute, 5 minutes or 15 minutes. Choosing a file or picture, or sharing, never locks it for at least 5 minutes, so " +
        "you can finish what you were doing without entering the passphrase again. The Lock button locks at once, and the " +
        "recent-apps preview of the journal is always blank.",

    "Fingerprint or Face Unlock" to
        "Tools, Passphrases, can turn on opening the cover with a fingerprint or face scan; the passphrase button is always " +
        "offered too. Tools, Key Card, can keep your key card on this phone behind a scan, so Secure and Ultimate entries that need " +
        "the key card can be opened by scanning instead of loading the card image. Only strong biometrics are accepted, and the " +
        "stored copies are erased if fingerprints or faces are added or removed, or the phone is reset: keep the saved key card " +
        "image as your backup and the passphrase in mind.",

    "Keys: Passphrase, Key Card, Profiles" to
        "Secure and Ultimate entries, and their attachments, can be protected by a passphrase, by a key card, or by both. A " +
        "key card alone means anyone who has the card image can read the entry; a passphrase alone is only as strong as the " +
        "passphrase. Entries protected this way open on any phone that has the app and the right passphrase and/or key card.\n\n" +
        "Key manager (Tools, Keys): a key profile saves a key card, a passphrase, or both on this phone behind a fingerprint or " +
        "face scan. This is only a convenience: it does not change how an entry is encrypted, so keep your key card image and " +
        "remember your passphrase, which are the real backup. When you encode or decode, the dialog offers your default profile, " +
        "loaded with a scan the first time you use it. Choose a key picks another profile for this one time, replacing whatever " +
        "was loaded, and can make it the new default. You can always type a passphrase and load a card image instead.\n\n" +
        "Device-locked entries (marked THIS PHONE ONLY): when encoding a Secure or Ultimate entry you can lock it to this phone. " +
        "A key that never leaves the phone's secure hardware is then mixed into the encryption, so the entry opens only on this " +
        "phone, with its passphrase and a fingerprint or face scan. If the phone is lost, reset or replaced, or its screen lock " +
        "is removed, the entry cannot be recovered by anyone. Adding a new fingerprint does not destroy it, which means anyone who " +
        "knows your screen lock PIN could add their finger and pass the scan; the passphrase is still required. Attachments added " +
        "to such an entry are locked the same way, and an edited copy keeps the setting.",

    "Password Vault" to
        "The Vault button on the main page opens a password vault for logins and secure notes. It is one encrypted file in a " +
        "hidden .vault folder inside your journal folder, next to KeyCards, with the previous saved version kept as a backup copy. " +
        "It has its own passphrase, its own key card, or both, separate from the app passphrase: choose when you create it, " +
        "and change it later with Protection. There is no recovery; if the passphrase or key card is lost the vault cannot be " +
        "opened (Erase the vault starts a new one and deletes the old).\n\n" +
        "Each item has a title, and for a login a username, password and website address, plus notes, tags, any extra fields you " +
        "add, and a favorite flag. Search looks through all of them. Generate makes a random password with the length and kinds " +
        "of characters you choose. Copy puts a password on the clipboard marked as sensitive and clears it after 30 seconds. The " +
        "vault stays open until the journal locks or you press Lock in the vault.\n\n" +
        "Import and Export are on the vault list. Export saves either an encrypted vault file (.cje), protected by a passphrase " +
        "you choose then, optionally with the loaded key card, or a plain CSV for other password managers, which is not encrypted " +
        "and needs a confirmation. Import reads an encrypted export or a CSV from Chrome, Edge, Firefox, Bitwarden, 1Password, " +
        "LastPass, KeePass or similar, recognised by the column headings. Items are added and nothing is removed; items already " +
        "in the vault are skipped unless you untick that. After a CSV import, Delete the CSV file removes it if Android allows. " +
        "Add my favorite passphrases copies your three favorites into the vault.",

    "Sharing" to
        "Cipher images: open an entry's Cipher Images pages. Press and hold one image to share just that one, or use Share all " +
        "images to send every image either as separate pictures or as one ZIP file.\n\n" +
        "Attachments: each attachment has a Share button. Encoded shares the encrypted file exactly as stored; it stays " +
        "protected. Decoded asks for the passphrase and shares an unencrypted copy, which waits in the app's cache and is deleted " +
        "within an hour.\n\n" +
        "Sharing a ZIP or a decoded copy needs a one-time addition to the app's manifest (a file provider named " +
        "journalshare), plus the file res/xml/journal_share_paths.xml. Sharing single images and encoded attachments does not.",

    "Video Previews and Cameras" to
        "Each video log shows a small preview picture, next to it in the attachment list and in the day list. The pictures are " +
        "kept inside the encrypted titles and notes file, not beside the entry, and are made when a video is saved; for an older " +
        "video, pressing Play makes one. The recorder can use the front or back camera: use the button beside Start recording, " +
        "and the app remembers your choice.",

    "Key Card Names, Folder and History" to
        "Tools, then Key Card: give a card a name before you create or save it. The name is used for the saved file name and in " +
        "the history, but is not written into the card. Save loaded card to the KeyCards folder puts the image in a KeyCards " +
        "folder inside your journal folder; note that this keeps the card beside the entries it protects. Key card history is an " +
        "encrypted list of every time a card was created, saved, loaded or used to encode or open something, naming the card, " +
        "the entry or file, and whether it worked. It can only be read while the journal is unlocked, and cards are shown by name " +
        "and a short fingerprint, never by their secret.",

    "Settings Backup" to
        "Tools, then Advanced, can export every option to a settings file and import it again, on this or another phone. The " +
        "file is encrypted with your key card, so the card must be loaded to export or import. Passphrases, favorites, titles, " +
        "entries, the key card and fingerprint keys are never in it.",

    "Debug Mode" to
        "Tools, then Advanced, has a Debug mode switch. Turning it on asks for the app passphrase or a fingerprint or face " +
        "scan, then allows screenshots and screen recording and stops the journal from locking when you leave the app. It switches " +
        "itself off whenever the app restarts, and a red DEBUG MODE label shows while it is on.",

    "Appearance" to
        "Tools, then General, lets you choose a theme: Follow the system, Light, Dark, White, Black, OLED black, Midnight or Sage. The change applies at once. Buttons are " +
        "raised and sink when pressed, and the frames are embossed, so you can tell at a glance what can be pressed.\n\n" +
        "Under Colors you can pick your own Main color, Secondary color, Background color and Font color with sliders, a hex code or the preset swatches. " +
        "The main color is used for the main buttons and highlights; the secondary color tints the frames and the lighter " +
        "buttons. Reset colors returns to the leather and gold defaults.",

    "Writing an Entry" to
        "1. Select a day and tap Add entry.\n" +
        "2. Choose a security mode above the text box.\n" +
        "3. Type the entry. Optionally attach files or record a voice memo.\n" +
        "4. Tap Encode and save, then enter the passphrase.\n\n" +
        "Each entry is saved in its own folder inside your journal folder: year, month, day, then the entry. " +
        "The folder name shows the time and mode, but never the contents.",

    "Titles and Notes" to
        "Give an entry a title and note when you write it, or later from its message page. The title shows above the " +
        "time and mode in the day list, so you can tell entries apart. Titles and notes are not stored with the entry: " +
        "they live in one encrypted list inside the app, with a key made from your app passphrase, and are matched to " +
        "entries by folder name only. Changing the app passphrase re-encrypts the list.\n\n" +
        "Tools, then Titles, can export the list, import an old one, or clear it. An export is encrypted with a passphrase " +
        "you choose (using your app passphrase is convenient) and stays in the app's private folder until you save a copy " +
        "elsewhere or delete it. Clearing removes every title and note from the app until you add new ones or import an " +
        "export. If you rename or move a day's folder, its titles no longer match.",

    "Modes" to
        "Word Cipher: every word has its own symbol. Anyone with the app can read it unless a passphrase shuffles the symbols. " +
        "Low security.\n\n" +
        "Letter Cipher: every character is written as one of many different symbols, picked at random, which hides letter " +
        "patterns. An optional passphrase decides which symbols mean what. Low security. Neither low-security mode " +
        "has an integrity check, and a wrong passphrase gives gibberish instead of an error.\n\n" +
        "Secure: the entry is compressed and encrypted with AES-256-GCM, using a key made from your passphrase. " +
        "Error-correction symbols let it survive smudges and misreads.\n\n" +
        "Ultimate: stronger key stretching (Argon2id) and extra error correction. It takes several seconds and about " +
        "128 MB of memory.\n\n" +
        "The mode buttons always run in the order Word Cipher, Letter Cipher, Secure, Ultimate. New entries start in the " +
        "default mode, which is Word Cipher unless you change it in Tools, then Advanced; that mode's button is shown first.",

    "Passphrases" to
        "Whenever you save or open an entry the app asks for its passphrase. Tick \"Remember until I lock the " +
        "journal\" to avoid typing it again until then. Use long random words for Secure and Ultimate; Tools has no " +
        "recovery for a forgotten one.\n\n" +
        "Favorite passphrases: Tools can store three standard passphrases. They appear as buttons for Word Cipher and Letter Cipher " +
        "entries only, and are stored encrypted by the Android key store on this device. They are not offered for Secure " +
        "or Ultimate entries, or when attachments are present.",

    "Reading an Entry" to
        "Tap an entry in the day list. The first page is the message. Tap Decode, enter the passphrase, and the text " +
        "appears. Swipe left to see the cipher images one at a time, or use the Message and Cipher Images buttons.\n\n" +
        "Edit as new entry decodes the text into the editor, so you can change it and save it again, with an option to " +
        "delete the original and its attachments are carried over. Delete this entry removes the whole entry folder after " +
        "you confirm.",

    "Attachments and Voice Memos" to
        "Files and voice memos are encrypted with AES-256-GCM using the passphrase you give, and saved in the entry's " +
        "folder with names matching the entry. The original file name is hidden inside the encrypted data. Files can be " +
        "up to 50 MB and memos up to 30 minutes.\n\n" +
        "You can add them while writing, or later from an entry's message page. Save decrypts a file to a place you " +
        "choose. Play decrypts a voice memo in memory and plays it, without writing the sound to storage. Recording " +
        "needs the microphone permission; while recording, the sound sits briefly in the app's private cache, then " +
        "is encrypted and wiped.",

    "Photos and Video Logs" to
        "Take photo in an entry's attachments uses the camera and saves the picture encrypted, like any other file. " +
        "Record video log uses the front camera, in standard definition for up to 3 minutes, and saves it encrypted too. " +
        "Nothing is kept in your gallery: the camera writes to the app's private cache, the file is encrypted, and the plain " +
        "copy is wiped. View shows an attached picture and Play plays a video log, both decrypted in memory only. " +
        "Before and during a video log, the buttons above the Start recording button pick a live background preview: None, " +
        "a color, a blurred copy of the room, or a picture. For a picture, Fill crops it to cover the frame, Whole shows all of it, " +
        "Width and Height match that side, and Stretch distorts it to fit; empty areas use the background color. The preview is a guide. When you save, the app replaces the background " +
        "in the recorded video, frame by frame, with a progress message, and saves the new version encrypted. Tools, then Video, " +
        "chooses whether the original recording is kept too, the quality of the background replacement, and whether quality improves in steps with a quick version saved first: higher quality gives sharper edges and clearer video but larger files and more time. On a saved video log, the Background button makes a new copy " +
        "with a different background. Replacing the background can take several minutes, so keep the app open and unlocked. " +
        "The camera and microphone permissions are asked the first time. On the Import Cipher Images panel, " +
        "Take a photo of a cipher chunk captures a printed page directly.",

    "Key Card" to
        "A key card is a second secret for Secure and Ultimate entries and attachments, drawn as a triangle of symbols. " +
        "Create one in Tools, save the PNG, and keep it away from the journal folder. Tick \"Also require a key card\" when " +
        "saving to use it; reading then needs both the passphrase and the card. The app holds the card in memory only, " +
        "so load it again after locking. Lose the card and anything that needed it cannot be recovered.",

    "Advanced Options" to
        "Tools, then Advanced Options, can switch on two extras for Secure and Ultimate entries.\n\n" +
        "File as the entry: choose a file instead of typing. It is compressed, encrypted and turned into cipher chunks.\n\n" +
        "Random shares: split an entry into 2 to 6 shares. Every share is needed to read it, and each alone reveals " +
        "nothing. Keep shares in different places; losing one loses the entry.",

    "Printing and Scanning" to
        "Tick \"Also save a printable sheet\" when saving to get all the cipher chunks on a sheet with a white border around each, " +
        "so you can print it and cut the cipher chunks apart. To read from paper later, photograph one cipher chunk at a time with " +
        "all four corner brackets visible, on a plain background in good light. Print each cipher chunk at least " +
        "13 to 16 cm wide.",

    "Importing Cipher Images" to
        "Select a day and tap Import Cipher Images to bring in cipher chunks made elsewhere, such as from the original " +
        "Cistercian Cipher app or from printed pages. Choose the mode they were made with, then add images, sheets, " +
        "photos or ZIP archives in any order. The app straightens photos, checks that the set is complete, and only " +
        "then saves it as a new entry on the selected day. If something is missing, it tells you which cipher chunks, and " +
        "nothing is saved. The images are stored as given, so decode the entry as usual.",

    "Privacy and Safety" to
        "- Screenshots are blocked inside the app.\n" +
        "- Folder and file names show dates, times, modes and attachment counts, but not contents.\n" +
        "- Saved images may be backed up to the cloud if the folder is synced. Choose a folder accordingly.\n" +
        "- There is no recovery for a lost entry passphrase, key card or share.\n" +
        "- This app was written for personal use and has not been independently reviewed. For high-stakes secrets, use " +
        "a reviewed tool such as age or GPG.",

    "Troubleshooting" to
        "No Add entry button: choose a journal folder in Tools first.\n\n" +
        "\"Wrong passphrase or damaged image\": check the passphrase, the mode and the images. If the entry used a key " +
        "card, load it in Tools.\n\n" +
        "Gibberish in a Word Cipher or Letter Cipher entry: the passphrase is wrong, or one was used and you left it blank.\n\n" +
        "\"Cannot open the folder\": Android has lost access to it. Choose it again in Tools.\n\n" +
        "Voice memo will not record: allow the microphone permission for the app in Android settings."
)

@Composable
fun JournalHelpScreen(onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Cistercian Journal Help", style = MaterialTheme.typography.headlineSmall)
        for ((title, body) in JOURNAL_HELP) {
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
