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
        let exported = try backup.encoded()
        let roundTrip = try Backup.read(exported)
        precondition(roundTrip.stories == backup.stories && roundTrip.library == backup.library)
        let json = try JSONSerialization.jsonObject(with: exported) as? [String: Any]
        precondition(Set(json?.keys.map { $0 } ?? []) == ["format", "version", "stories", "library"])

        var local = LocalState()
        precondition(local.merge(backup) == (1, 1))
        local.stories[0].draft = "Мой черновик"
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
        let empty = try AppDisk.read(from: path)
        precondition(empty == nil)
        try AppDisk.write(local, to: path)
        let reread = try AppDisk.read(from: path)
        precondition(reread?.stories == local.stories && reread?.library == local.library)
        precondition(reread?.fontSize == 74 && reread?.hue == 241 && reread?.brightness == 67)
        precondition(reread?.provider == "Gemini" && reread?.models == local.models)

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
        print("iOS storage smoke tests passed: Android backup, export, merge, settings, branches, and corruption protection.")
    }
}
