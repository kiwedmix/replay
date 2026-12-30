import Foundation

@main
struct ReplayDataTests {
    static func main() throws {
        let android = """
        {
          "format": "replay-local-backup", "version": 1,
          "stories": [{
            "id": "test-android-1", "title": "Сигнал маяка", "era": "1905", "world": "Порт", "point": "",
            "people": [{"name": "Мира", "age": "29", "job": "Архивист", "notes": "Работает ночью"}], "player": 0,
            "turns": [{"answer": "", "scene": "Маяк зажёгся.", "options": ["А", "Б", "В", "Г"]}]
          }],
          "library": [{"name":"Мира","age":"29","job":"Архивист","notes":"Работает ночью"}]
        }
        """
        let data = Data(android.utf8)
        let backup = try Backup.read(data)
        precondition(backup.stories.count == 1 && backup.library.count == 1)
        precondition(backup.stories[0].draft == "" && backup.library[0].traits == "")
        precondition(backup.stories[0].exportText() == "Сигнал маяка\n\nМаяк зажёгся.\n")
        precondition(backup.stories[0].exportMarkdown() == "# Сигнал маяка\n\nМаяк зажёгся.\n")
        precondition(Person.isAdultAge("18") && Person.isAdultAge("00029") && Person.isAdultAge("100"))
        precondition(!Person.isAdultAge("17") && !Person.isAdultAge("0") && !Person.isAdultAge("18 лет"))
        precondition(backup.stories[0].minResponseWords==0 && backup.stories[0].maxResponseWords==0)
        precondition(Story.parseResponseWords(minimum:"",maximum:"0")?.minimum==0)
        precondition(Story.parseResponseWords(minimum:"50",maximum:"600")?.maximum==600)
        precondition(Story.parseResponseWords(minimum:"200",maximum:"100")==nil)
        precondition(Story.parseResponseWords(minimum:"-1",maximum:"0")==nil)
        precondition(Story.parseResponseWords(minimum:"1.5",maximum:"0")==nil)
        precondition(Story.parseResponseWords(minimum:"0",maximum:"3001")==nil)
        var bounded=backup.stories[0]
        bounded.minResponseWords=50;bounded.maxResponseWords=600
        let boundedBackup=try Backup.read(Backup(stories:[bounded]).encoded())
        precondition(boundedBackup.stories[0].minResponseWords==50 && boundedBackup.stories[0].maxResponseWords==600)
        var independent=try bounded.branch(name:"Branch",keepTurns:1)
        precondition(independent.minResponseWords==50 && independent.maxResponseWords==600)
        independent.maxResponseWords=500
        precondition(bounded.maxResponseWords==600)
        var monoState=LocalState()
        monoState.monochrome=true;monoState.hue=70;monoState.brightness=33
        let monoReload=try JSONDecoder().decode(LocalState.self,from:JSONEncoder().encode(monoState))
        precondition(monoReload.monochrome && monoReload.hue==70 && monoReload.brightness==33)
        let defaultState=try JSONDecoder().decode(LocalState.self,from:Data("{\"stories\":[],\"library\":[]}".utf8))
        precondition(!defaultState.monochrome)
        let exported = try backup.encoded()
        let roundTrip = try Backup.read(exported)
        precondition(roundTrip.stories == backup.stories && roundTrip.library == backup.library)
        let json = try JSONSerialization.jsonObject(with: exported) as? [String: Any]
        precondition(Set(json?.keys.map { $0 } ?? []) == ["format", "version", "stories", "library", "settingsLibrary", "folders", "notesLibrary"])

        // Fixture bytes test the portable storage budget, independent of Apple's image decoder.
        let portrait=Data(repeating:0xA7,count:147_456).base64EncodedString()
        precondition(portrait.utf8.count==Person.maxAvatarSize)
        let hd=Person(name:"Портрет",avatar:portrait)
        let portraitBackup=try Backup.read(Backup(library:[hd]).encoded())
        precondition(portraitBackup.library.first?.avatar==portrait)
        let oversized=Person(name:"Слишком большой",avatar:portrait+"AAAA")
        precondition(oversized.avatar.isEmpty)

        precondition(backup.stories[0].language=="ru" && backup.stories[0].formattingEnabled)
        precondition(backup.library[0].languages.isEmpty)
        let multilingual=Person(name:"Мира",languages:["Deutsch","en","DE","French","日本語","FRENCH"])
        let messages=["Eins","Zwei","Drei","Vier"]
        let firstLocalized=Turn(scene:"**Der Hafen**",options:messages)
        let lastLocalized=Turn(answer:"Aufmachen",scene:"*Es ist dunkel.*",options:messages)
        var localized=Story(title:"Der Hafen",people:[multilingual],player:0,turns:[firstLocalized,lastLocalized],draft:"Ein Entwurf",language:"de",formattingEnabled:false)
        try localized.addRevision(Turn(answer:lastLocalized.answer,scene:"**Eine Lampe**",options:messages))
        let editing=localized.editableText.replacingOccurrences(of:"\n",with:"\r\n")
        try localized.replaceEditableText(editing.replacingOccurrences(of:"Eine Lampe",with:"Zwei Lampen").replacingOccurrences(of:"Der Hafen",with:"Am Hafen"))
        precondition(localized.point=="**Am Hafen**")
        let beforeInvalidEdit=localized
        do {
            try localized.replaceEditableText("Only one post")
            preconditionFailure("Accepted a wrong separator count")
        } catch ReplayDataError.invalidPostSeparators {}
        precondition(localized==beforeInvalidEdit)
        precondition(localized.revisionIndex==1 && localized.revisions.first==lastLocalized)
        precondition(localized.turns.last?.scene=="**Zwei Lampen**" && localized.turns.last?.answer=="Aufmachen")
        precondition(localized.turns.last?.options==messages && localized.draft=="Ein Entwurf")
        let localizedBackup=try Backup.read(Backup(stories:[localized],library:[multilingual]).encoded())
        precondition(localizedBackup.stories==[localized] && localizedBackup.library[0].languages==["de","en","French","日本語"])
        precondition(localizedBackup.stories[0].exportMarkdown().contains("**Zwei Lampen**"))
        precondition(localizedBackup.stories[0].exportText().contains("Zwei Lampen") && !localizedBackup.stories[0].exportText().contains("**"))

        // Full editor saves protected post fields directly. A literal line of dashes
        // belongs to the story, not the structural separator, and may be edited freely.
        var protectedPosts=localized
        let literalSeparator=String(repeating:"—",count:24)
        let openingEdit="**Am Hafen**\n\n"+literalSeparator+"\n\nEin neuer Satz."
        try protectedPosts.replaceEditablePosts([openingEdit,"**Drei Lampen**"])
        precondition(protectedPosts.point==openingEdit && protectedPosts.turns.first?.scene==openingEdit)
        precondition(protectedPosts.turns.last?.scene=="**Drei Lampen**")
        precondition(protectedPosts.revisionIndex==1 && protectedPosts.revisions.first==lastLocalized)
        precondition(protectedPosts.turns.last?.answer=="Aufmachen" && protectedPosts.turns.last?.options==messages)
        precondition(protectedPosts.draft=="Ein Entwurf")
        let protectedSnapshot=protectedPosts
        do {
            try protectedPosts.replaceEditablePosts(["Changed opening"," \n "])
            preconditionFailure("Accepted an empty post")
        } catch ReplayDataError.invalidPostContent {}
        do {
            try protectedPosts.replaceEditablePosts(["Only one post"])
            preconditionFailure("Accepted wrong post count")
        } catch ReplayDataError.invalidPostContent {}
        precondition(protectedPosts==protectedSnapshot)
        let protectedBackup=try Backup.read(Backup(stories:[protectedPosts]).encoded())
        precondition(protectedBackup.stories==[protectedPosts])

        var local = LocalState()
        local.interfaceLanguage="en"
        precondition(local.merge(backup) == (1, 1))
        local.stories[0].draft = "Мой черновик"
        let olderPreferences = try JSONDecoder().decode(LocalState.self, from: Data("{\"stories\":[],\"library\":[]}".utf8))
        precondition(olderPreferences.readerTypeface == .book && olderPreferences.interfaceLanguage=="ru")
        let malformed = try JSONDecoder().decode(LocalState.self,
            from: Data("{\"stories\":[],\"library\":[],\"readerTypeface\":{\"bad\":true}}".utf8))
        precondition(malformed.readerTypeface == .book)
        let invalidFont = try JSONDecoder().decode(LocalState.self,
            from: Data("{\"stories\":[],\"library\":[],\"readerTypeface\":\"installed:invalid/name\"}".utf8))
        precondition(invalidFont.readerTypeface == .book)
        precondition(ReaderTypeface.installedFont(postScriptName:"TimesNewRomanPSMT") != nil)
        precondition(ReaderTypeface.installedFont(postScriptName:"Not a valid name") == nil)
        let safeFontName = "F6DE03A8-37DA-4492-9879-D16030FBA314.otf"
        let fileFont = ReaderTypeface.importedFont(postScriptName: "ExampleFamily", filename: safeFontName)
        precondition(fileFont == .file(name: "ExampleFamily", filename: safeFontName))
        precondition(ReaderTypeface.importedFont(postScriptName: "ExampleFamily", filename: "../evil.otf") == nil)
        let fileFontData = try JSONEncoder().encode(fileFont)
        let restoredFileFont = try JSONDecoder().decode(ReaderTypeface.self, from: fileFontData)
        precondition(fileFont == restoredFileFont)
        local.readerTypeface = .installed("TimesNewRomanPSMT")
        local.fontSize = 74
        local.hue = 241
        local.brightness = 67
        local.provider = "Gemini"
        local.models = ["Gemini": "fixture-model"]
        precondition(local.merge(backup) == (0, 0) && local.stories[0].draft == "Мой черновик")
        let branch = try local.stories[0].branch(name: "Другая ветка", keepTurns: 1)
        precondition(branch.title == "Другая ветка" && branch.id != local.stories[0].id && branch.draft.isEmpty)
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let path = dir.appendingPathComponent("local.json")
        defer { try? FileManager.default.removeItem(at: dir) }
        var edited=backup.stories[0]
        let original=edited.turns[0]
        let anotherOpening=Turn(scene:original.scene,options:["Д","Е","Ж","З"])
        try edited.addRevision(anotherOpening)
        precondition(edited.revisionIndex==1 && edited.revisionCount==2)
        edited.selectRevision(0)
        precondition(edited.turns[0]==original && edited.revisions==[original,anotherOpening])
        let updated=Turn(answer:"Подойти",scene:"Мира подошла.\n\nСвет погас.",options:["А","Б","В","Г"])
        let variant=Turn(answer:updated.answer,scene:"Мира подошла.\n\nИз-за двери послышался голос.",options:["Д","Е","Ж","З"])
        edited.clearRevisions()
        edited.turns.append(updated)
        try edited.addRevision(variant)
        let versionBytes=try Backup(stories:[edited]).encoded()
        let reopened=try Backup.read(versionBytes).stories[0]
        precondition(reopened.revisions==[updated,variant] && reopened.revisionIndex==1)
        precondition(reopened.exportText().contains("Из-за двери") && !reopened.exportText().contains("Свет погас."))
        let chosenBranch=try reopened.branch(name:"Ветка последней версии",keepTurns:2)
        precondition(chosenBranch.revisionCount==1 && chosenBranch.turns.last==variant)
        let malformedRevision=String(decoding:versionBytes,as:UTF8.self).replacingOccurrences(of:"\"selectedRevision\":1",with:"\"selectedRevision\":1000")
        let salvaged=try Backup.read(Data(malformedRevision.utf8)).stories[0]
        precondition(salvaged.revisionCount==1 && salvaged.turns.last==variant)

        let empty = try AppDisk.read(from: path)
        precondition(empty == nil)
        try AppDisk.write(local, to: path)
        let reread = try AppDisk.read(from: path)
        precondition(reread?.stories == local.stories && reread?.library == local.library)
        precondition(reread?.interfaceLanguage=="en" && reread?.stories.first?.language=="ru")
        precondition(reread?.readerTypeface == .installed("TimesNewRomanPSMT"))
        precondition(reread?.fontSize == 74 && reread?.hue == 241 && reread?.brightness == 67)
        precondition(reread?.provider == "Gemini" && reread?.models == local.models)

        // A separate novel with the same title and a branch both survive deletion by ID.
        precondition(local.stories.count >= 1)
        let doomed = local.stories[0]
        let sameTitle = try doomed.branch(name: doomed.title, keepTurns: 1)
        var deletionFixture = local
        deletionFixture.stories.append(contentsOf: [sameTitle, branch])
        try AppDisk.write(deletionFixture, to: path)
        precondition(deletionFixture.removeStory(id: doomed.id))
        precondition(!deletionFixture.removeStory(id: doomed.id))
        try AppDisk.write(deletionFixture, to: path)
        let afterDeletion = try AppDisk.read(from: path)
        precondition(afterDeletion?.stories == local.stories.dropFirst() + [sameTitle, branch])
        precondition(afterDeletion?.library == local.library)
        precondition(afterDeletion?.models == local.models && afterDeletion?.readerTypeface == local.readerTypeface)
        let olderBackup = try Backup.read(exported)
        precondition(olderBackup.stories.first?.id == doomed.id)

        let corrupted = Data("{corrupt".utf8)
        try corrupted.write(to: path)
        do {
            try AppDisk.write(LocalState(), to: path)
            preconditionFailure("Corrupt data was overwritten")
        } catch ReplayDataError.damagedStorage {}
        let kept = try Data(contentsOf: path)
        precondition(kept == corrupted)
        for invalid in [
            android.replacingOccurrences(of: "\"player\": 0", with: "\"player\": 9"),
            android.replacingOccurrences(of: "\"Г\"", with: "\"В\""),
            android.replacingOccurrences(of: "\"version\": 1", with: "\"version\": 2")
        ] {
            do {
                _ = try Backup.read(Data(invalid.utf8))
                preconditionFailure("Invalid backup was accepted")
            } catch is ReplayDataError {}
        }
        let folder=StoryFolder(name:"Цикл")
        let setting=SettingCard(title:"Гавань",era:"XX век",world:"Город")
        var older=edited
        older.clearRevisions()
        let suffix=older.turns.last!
        older.folderId=folder.id; older.tones=["Мистика","Драма"]
        let alternative=Turn(scene:"Иное начало.",options:older.turns[0].options)
        try older.addRevision(alternative,at:0)
        precondition(older.turns.last==suffix && older.revisions(at:0).count==2 && older.revisionIndex(at:0)==1)
        let historicalRoundTrip=try Backup.read(Backup(stories:[older],settingsLibrary:[setting],folders:[folder]).encoded())
        precondition(historicalRoundTrip.stories[0]==older && historicalRoundTrip.settingsLibrary==[setting] && historicalRoundTrip.folders==[folder])
        older.selectRevision(0,at:0)
        let earlyBranch=try older.branch(name:"Ветка",keepTurns:1)
        precondition(earlyBranch.turns.count==1 && earlyBranch.folderId==folder.id && older.turns.last==suffix)
        var merged=LocalState()
        _=merged.merge(historicalRoundTrip);_=merged.merge(historicalRoundTrip)
        precondition(merged.settingsLibrary.count==1 && merged.folders.count==1 && merged.stories.count==1)
        var colored=older
        precondition(colored.accentHue==nil && colored.accentBrightness==nil)
        let inherited=colored.effectiveAccent(globalHue:189,globalBrightness:91)
        precondition(inherited.hue==189 && inherited.brightness==91)
        colored.setAccent(hue:303,brightness:68)
        let coloredBackup=try Backup.read(Backup(stories:[colored]).encoded())
        precondition(coloredBackup.stories[0].accentHue==303 && coloredBackup.stories[0].accentBrightness==68)
        let coloredBranch=try colored.branch(name:"Цветная ветка",keepTurns:1)
        precondition(coloredBranch.accentHue==303 && coloredBranch.accentBrightness==68)
        let localOverride=colored.effectiveAccent(globalHue:42,globalBrightness:50)
        precondition(localOverride.hue==303 && localOverride.brightness==68)
        colored.setAccent(hue:nil,brightness:nil)
        let reset=colored.effectiveAccent(globalHue:42,globalBrightness:50)
        precondition(reset.hue==42 && reset.brightness==50 && coloredBranch.accentHue==303)
        colored.setAccent(hue:999,brightness:-5)
        precondition(colored.accentHue==359 && colored.accentBrightness==10)
        for hue in 0...359 {
            for brightness in [10.0,31.0,55.0,100.0] {
                for fresh in [true,false] {
                    let surface=ReplayGlassColors.maximumCard(Double(hue),brightness,fresh:fresh)
                    precondition(ReplayGlassColors.contrast((0.96,0.96,0.96),surface)>=4.5)
                    precondition(ReplayGlassColors.contrast((0.84,0.84,0.84),surface)>=4.5)
                }
            }
        }
        precondition(ReplayGlassColors.strength(31)>0.79 && ReplayGlassColors.strength(31)<ReplayGlassColors.strength(100))
        let wrapped=ReplayGlassColors.hsl(-20,0.54,0.26)
        let positive=ReplayGlassColors.hsl(340,0.54,0.26)
        precondition(wrapped.0==positive.0 && wrapped.1==positive.1 && wrapped.2==positive.2)
        let renamedFolder=StoryFolder(name:"Первоначальная папка")
        var renameFixture=LocalState()
        renameFixture.folders=[renamedFolder]
        var folderStory=older
        folderStory.folderId=renamedFolder.id
        renameFixture.stories=[folderStory]
        precondition(renameFixture.renameFolder(id:renamedFolder.id,name:"  Новое имя  "))
        precondition(renameFixture.folders[0].id==renamedFolder.id && renameFixture.folders[0].name=="Новое имя")
        precondition(renameFixture.stories[0]==folderStory)
        precondition(!renameFixture.renameFolder(id:renamedFolder.id,name:"  \n"))
        precondition(!renameFixture.renameFolder(id:"missing",name:"Не найдено"))
        let renameRoundTrip=try JSONDecoder().decode(LocalState.self,from:JSONEncoder().encode(renameFixture))
        precondition(renameRoundTrip.folders==renameFixture.folders && renameRoundTrip.stories==renameFixture.stories)
        let renameBackup=try Backup.read(Backup(stories:renameFixture.stories,folders:renameFixture.folders).encoded())
        precondition(renameBackup.folders[0].id==renamedFolder.id && renameBackup.folders[0].name=="Новое имя")
        precondition(renameBackup.stories[0].folderId==renamedFolder.id)
        precondition(ReplayTextSizing.factor(45)==0.45)
        precondition(ReplayTextSizing.factor(75)==0.75)
        precondition(ReplayTextSizing.factor(100)==1)
        precondition(ReplayTextSizing.factor(10)==0.45 && ReplayTextSizing.factor(200)==1)
        precondition(ReplayTextSizing.factor(Double.nan)==0.90)
        precondition(ReplayLayoutSizing.settingCardHeight(width:300,idealHeight:135)==135)
        precondition(ReplayLayoutSizing.settingCardHeight(width:300,idealHeight:400)==225)
        precondition(ReplayLayoutSizing.settingCardHeight(width:600,idealHeight:190)==190)
        precondition(ReplayLayoutSizing.settingCardHeight(width:0,idealHeight:190)==0)

        // Old Android/iOS exports share deterministic person identity. New records can have explicit UUIDs.
        let legacy=Person(name:"Элиас",age:"29",job:"Архивист",notes:"Любит тишину")
        precondition(legacy.id=="legacy-14bb0515daf95c9d")
        let personID="person-fixed"
        var stable=Person(name:"Mira",id:personID)
        stable.name="Renamed"
        precondition(stable.id==personID)
        let critical=MemoryNote(id:"critical",title:"Canon",text:"Never forget the silver key.",
                                tags:["key"],kind:"critical",personIds:[personID],knownBy:["author"])
        let ordinary=MemoryNote(id:"ordinary",title:"Setting",text:"The archive closes at night.",
                                settingIds:["world-fixed"])
        let unrelated=MemoryNote(id:"unrelated",text:"Unlinked")
        var withMemory=Story(title:"Memory",people:[stable],player:0,turns:[
            Turn(scene:"Opening",options:["A","B","C","D"]),
            Turn(answer:"Look",scene:"A silver key gleamed.",options:["A","B","C","D"])
        ],settingId:"world-fixed")
        withMemory.attachLinkedNotes([critical,ordinary,unrelated])
        withMemory.attachLinkedNotes([critical,ordinary])
        precondition(withMemory.notes.map(\.id)==["critical","ordinary"])
        var changedNote=critical; changedNote.text="Global edit"
        withMemory.attachLinkedNotes([changedNote])
        precondition(withMemory.notes.first?.text==critical.text)
        withMemory.setBudget(window:4096,reserve:512)
        withMemory.notes.append(MemoryNote(id:"plot2",text:"Later discovery",kind:"plot",atTurn:2))
        withMemory.notes.append(MemoryNote(id:"plot1",text:"First event",kind:"plot",atTurn:1))
        let memoryBranch=try withMemory.branch(name:"Earlier",keepTurns:1)
        precondition(memoryBranch.notes.map(\.id)==["critical","ordinary","plot1"])
        var editedMemory=withMemory
        try editedMemory.replaceEditablePosts(["Opening","Changed prose"])
        precondition(editedMemory.notes.first(where:{$0.id=="plot2"})?.enabled==false)
        precondition(editedMemory.notes.first(where:{$0.id=="plot1"})?.enabled==true)
        precondition(withMemory.notes.first(where:{$0.id=="plot2"})?.enabled==true)
        let notesBackup=try Backup.read(Backup(stories:[withMemory],library:[stable],notesLibrary:[critical,ordinary]).encoded())
        precondition(notesBackup.stories==[withMemory] && notesBackup.notesLibrary==[critical,ordinary])
        precondition(notesBackup.stories[0].contextWindow==4096 && notesBackup.stories[0].outputReserve==512)
        var existing=LocalState(); existing.notesLibrary=[changedNote]
        _=existing.merge(notesBackup);_=existing.merge(notesBackup)
        precondition(existing.notesLibrary==[changedNote,ordinary])
        precondition(existing.stories==[withMemory])
        // New library links copy into existing eligible stories, including plot templates;
        // never overwrite a local edit or change a story with an in-flight request.
        var linkedState=LocalState()
        var eligible=withMemory; eligible.id="eligible"
        var busy=withMemory; busy.id="busy"
        linkedState.stories=[eligible,busy]
        let template=MemoryNote(id:"plot-template",text:"The archive was once a station.",kind:"plot",
                                storyIds:["eligible","busy"])
        linkedState.upsertNote(template,skipping:["busy"])
        precondition(linkedState.stories[0].notes.contains(template) && !linkedState.stories[1].notes.contains(template))
        var localEdit=template; localEdit.text="My local version."
        if let index=linkedState.stories[0].notes.firstIndex(where:{$0.id==template.id}) {
            linkedState.stories[0].notes[index]=localEdit
        }
        var libraryEdit=template; libraryEdit.text="New library version."
        linkedState.upsertNote(libraryEdit)
        precondition(linkedState.stories[0].notes.contains(localEdit) && linkedState.stories[1].notes.contains(libraryEdit))
        var checkpoints=withMemory
        let earlier=MemoryNote(id:"plot-summary:\(checkpoints.id):1",text:"Older checkpoint",kind:"plot",atTurn:1)
        let later=MemoryNote(id:"plot-summary:\(checkpoints.id):2",text:"Later checkpoint",kind:"plot",atTurn:2)
        checkpoints.notes.append(contentsOf:[earlier,later])
        let earlierBranch=try checkpoints.branch(name:"Before later",keepTurns:1)
        precondition(earlierBranch.notes.contains(earlier) && !earlierBranch.notes.contains(later))
        precondition(checkpoints.notes.contains(earlier) && checkpoints.notes.contains(later))
        // Offline credential vault fixture: no system Keychain or network calls.
        let legacyKey="test-gemini-legacy-AAAA"
        let secondKey="test-gemini-new-BBBB"
        let groqKey="test-groq-secret-CCCC"
        var secureItems=["Gemini":Data(legacyKey.utf8)]
        var failVaultWrite=false
        func vault()->ProviderKeyStorage {
            ProviderKeyStorage(readBytes:{secureItems[$0]},writeBytes:{provider,bytes in
                if failVaultWrite {throw ReplayDataError.keychainFailure}
                secureItems[provider]=bytes
            })
        }
        let oldBytes=secureItems["Gemini"]
        let first=try vault().summary("Gemini")
        let firstID=first.entries[0].id
        precondition(first.entries.count==1 && first.selectedID==firstID)
        precondition(first.entries[0].mask=="••••AAAA")
        precondition(secureItems["Gemini"]==oldBytes) // Read-only legacy migration is lazy.
        let initialKey=try vault().active("Gemini")
        precondition(initialKey==legacyKey)

        var activeProvider="Gemini"
        try vault().save("Groq",newKey:groqKey,selectedID:nil){activeProvider="Groq"}
        let groq=try vault().summary("Groq")
        let groqID=groq.selectedID!
        precondition(activeProvider=="Groq" && groq.entries.count==1)
        try vault().save("Gemini",newKey:"",selectedID:firstID){activeProvider="Gemini"}
        let switchedBack=try vault().active("Gemini")
        precondition(activeProvider=="Gemini" && switchedBack==legacyKey)

        // Add new key atomically with the active pointer; never overwrite old key.
        try vault().save("Gemini",newKey:secondKey,selectedID:firstID){}
        let afterReplace=try vault().summary("Gemini")
        let secondID=afterReplace.selectedID!
        precondition(afterReplace.entries.count==2 && secondID != firstID)
        let activeNew=try vault().active("Gemini")
        let storedOld=try vault().key("Gemini",id:firstID)
        precondition(activeNew==secondKey && storedOld==legacyKey)
        // Simulates pressing check with a previously saved entry: reading it
        // does not activate or commit it.
        let stillNew=try vault().summary("Gemini")
        precondition(stillNew==afterReplace)
        try vault().save("Gemini",newKey:"  "+secondKey+"  ",selectedID:firstID){}
        let dedup=try vault().summary("Gemini")
        precondition(dedup==afterReplace)
        try vault().save("Gemini",newKey:"",selectedID:firstID){}
        let restored=try vault().active("Gemini")
        precondition(restored==legacyKey)
        // Different provider remains independent, and a fresh storage object
        // reads the persisted vault on each access (restart).
        let otherActive=try vault().active("Groq")
        precondition(otherActive==groqKey)
        let beforeFailure=secureItems
        for invalid in ["fixture\nkey","fixture\u{0000}key"] {
            do {
                try vault().save("Gemini",newKey:invalid,selectedID:firstID){}
                preconditionFailure("invalid key accepted")
            } catch {precondition(secureItems==beforeFailure)}
        }
        var committed=false
        failVaultWrite=true
        do {
            try vault().save("Gemini",newKey:"test-never-saved",selectedID:firstID){committed=true}
            preconditionFailure("vault write failure must throw")
        } catch {precondition(!committed && secureItems==beforeFailure)}
        failVaultWrite=false
        do {
            try vault().save("Gemini",newKey:"test-rolled-back",selectedID:firstID){
                throw ReplayDataError.missingStorage
            }
            preconditionFailure("app storage failure must roll back")
        } catch {precondition(secureItems==beforeFailure)}
        // Legacy rollback restores exact bytes, not a second fallback item.
        secureItems["Kimi"]=Data("test-legacy-kimi-DDDD".utf8)
        let kimiOriginal=secureItems["Kimi"]
        do {
            try vault().save("Kimi",newKey:"test-key-rejected",selectedID:"legacy"){
                throw ReplayDataError.missingStorage
            }
            preconditionFailure("legacy rollback must throw")
        } catch {precondition(secureItems["Kimi"]==kimiOriginal)}

        // Explicit deletion by stable ID is durable and never silently switches
        // active billing credentials; a backup import cannot restore a secret.
        try vault().delete("Gemini",id:firstID)
        let afterDelete=try vault().summary("Gemini")
        let noActive=try vault().active("Gemini")
        precondition(afterDelete.entries.map(\.id)==[secondID] && afterDelete.selectedID==nil && noActive.isEmpty)
        do {
            try vault().save("Gemini",newKey:"",selectedID:firstID){committed=true}
            preconditionFailure("deleted IDs cannot be reselected")
        } catch {precondition(!committed)}
        try vault().save("Gemini",newKey:"",selectedID:secondID){}
        try vault().delete("Gemini",id:secondID)
        let noGemini=try vault().summary("Gemini")
        precondition(noGemini == .empty)
        let otherSaved=try vault().summary("Groq")
        precondition(otherSaved.selectedID==groqID)
        try vault().delete("Kimi",id:"legacy")
        let noKimi=try vault().summary("Kimi")
        precondition(noKimi == .empty)
        let noKimiAgain=try vault().active("Kimi")
        precondition(noKimiAgain.isEmpty)
        let fakeOAuth=Data("{\"fixture\":true}".utf8)
        secureItems["Replay.ChatGPT.oauth.v1"]=fakeOAuth
        for account in ["ChatGPT","Replay.ChatGPT.oauth.v1","Демо"] {
            do {
                _=try vault().summary(account)
                preconditionFailure("OAuth and Demo are not provider keys")
            } catch {}
            do {
                try vault().save(account,newKey:"test-no-write",selectedID:nil){}
                preconditionFailure("OAuth and Demo must reject API key writes")
            } catch {}
        }
        precondition(secureItems["Replay.ChatGPT.oauth.v1"]==fakeOAuth)
        secureItems["SiliconFlow"]=Data([0])+Data("ReplayProviderKeys:{".utf8)
        let unreadable=secureItems["SiliconFlow"]
        do {
            try vault().save("SiliconFlow",newKey:"test-no-overwrite",selectedID:nil){}
            preconditionFailure("malformed history cannot be overwritten")
        } catch {precondition(secureItems["SiliconFlow"]==unreadable)}
        var keylessState=LocalState()
        keylessState.provider="Groq";keylessState.models["Groq"]="model-id"
        _=keylessState.merge(roundTrip)
        let stateJSON=String(decoding:try JSONEncoder().encode(keylessState),as:UTF8.self)
        let backupJSON=String(decoding:try Backup(stories:keylessState.stories,library:keylessState.library).encoded(),as:UTF8.self)
        for key in [legacyKey,secondKey,groqKey] {
            precondition(!stateJSON.contains(key) && !backupJSON.contains(key))
        }
        let afterImport=try vault().summary("Gemini")
        precondition(afterImport == .empty)
        print("Provider key history fixtures passed: legacy, provider switch, replacement, selection, dedupe, restart, rollback, deletion and backup exclusion.")
        print("iOS storage smoke tests passed: Android backup, export, merge, settings, branches, deletion by ID, and corruption protection.")
    }
}
