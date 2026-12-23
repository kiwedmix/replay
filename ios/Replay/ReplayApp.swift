import SwiftUI

@main
@MainActor
struct ReplayApp: App {
    @StateObject private var store = ReplayStore()
    var body: some Scene {
        WindowGroup {
            ReplayShelf().environmentObject(store)
                .environment(\.replayGlass,store.glassPalette)
                .tint(store.glassPalette.readable).preferredColorScheme(.dark)
        }
    }
}

private enum ReplayRoute: Hashable { case setup, story(String) }
private enum ShelfTab: Int, CaseIterable {
    case library, people, worlds, settings
    var title: String {
        switch self { case .library:"Новеллы"; case .people:"Персонажи"; case .worlds:"Сеттинги"; case .settings:"Настройки" }
    }
    var icon: String {
        switch self { case .library:"book.closed"; case .people:"person.crop.square"; case .worlds:"globe"; case .settings:"gearshape" }
    }
}
struct ReplayShelf: View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Namespace private var nav
    @State private var tab:ShelfTab = .library
    @State private var path:[ReplayRoute]=[]
    @State private var edit:EditLibrary?
    @State private var deleting:Int?
    @State private var confirmDelete=false
    @State private var folder:String?
    @State private var newFolder=false
    @State private var folderTitle=""

    struct EditLibrary: Identifiable {
        var index:Int?
        var card:Person
        var id:Int { index ?? -1 }
    }
    private let columns=[GridItem(.flexible(),spacing:10),GridItem(.flexible(),spacing:10)]

    var body: some View {
        NavigationStack(path:$path) {
            Group {
                switch tab {
                case .library: library
                case .people: people
                case .worlds: ReplaySettingLibrary()
                case .settings: SettingsView()
                }
            }
            .background(ReplayGlassBackground())
            .safeAreaInset(edge:.bottom) { navigation }
            .toolbar(.hidden,for:.navigationBar)
            .navigationDestination(for:ReplayRoute.self) { route in
                switch route {
                case .setup:
                    NovelSetupView { id in
                        if let folder { store.moveStory(id,to:folder) }
                        path=[.story(id)]
                    }
                case let .story(id):
                    StoryReader(id:id,onDeleted:{
                        tab = .library
                        path.removeAll()
                    })
                }
            }
        }
        .alert("Новая папка",isPresented:$newFolder) { TextField("Название",text:$folderTitle);Button("Создать") { _=store.addFolder(folderTitle);folderTitle="" };Button("Отмена",role:.cancel){} }
        .sheet(item:$edit) { item in
            CharacterEditor(initial:item.card) { store.setLibrary($0,index:item.index) }
        }
        .confirmationDialog("Удалить карточку?",isPresented:$confirmDelete,titleVisibility:.visible) {
            Button("Удалить",role:.destructive) {
                if let index=deleting { store.deleteLibrary(index) }
                deleting=nil
            }
            Button("Отмена",role:.cancel) { deleting=nil }
        } message: { Text("Карточка исчезнет из библиотеки. В уже созданных новеллах она останется.") }
        .alert("Replay",isPresented:Binding(get:{store.error != nil},set:{if !$0 { store.error=nil }})) {
            Button("Понятно",role:.cancel) { store.error=nil }
        } message:{ Text(store.error ?? "") }
    }
    private var library: some View {
        ScrollView {
            VStack(alignment:.leading,spacing:16) {
                ViewThatFits(in:.horizontal) {
                    HStack(alignment:.top,spacing:8) {
                        libraryHeading.fixedSize(horizontal:true,vertical:true)
                        Spacer(minLength:8)
                        wordmark.fixedSize(horizontal:true,vertical:true)
                    }
                    VStack(alignment:.leading,spacing:4) {
                        libraryHeading.fixedSize(horizontal:false,vertical:true)
                        wordmark.frame(maxWidth:.infinity,alignment:.trailing)
                    }
                }
                VStack(alignment:.leading,spacing:11) {
                    Text("Новая новелла").font(store.pixel(.card)).accessibilityAddTraits(.isHeader)
                    Text("Как долго ты готов продолжать?").font(.subheadline).foregroundStyle(ReplayTheme.muted)
                    Button { path.append(.setup) } label: { Text("К звёздам и безднам").frame(maxWidth:.infinity) }
                        .buttonStyle(ReplayButtonStyle(accent:store.accent))
                        .disabled(store.unreadable)
                }.frame(maxWidth:.infinity, minHeight:155, alignment:.leading)
                    .padding(16).replayGlassSurface(radius:ReplayRadius.card)
                if let folder {
                    Button { self.folder=nil } label:{ Label("Все папки",systemImage:"chevron.left").frame(maxWidth:.infinity,alignment:.leading) }.buttonStyle(ReplayButtonStyle())
                    Text(store.data.folders.first(where:{$0.id==folder})?.name ?? "").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader)
                } else {
                    Text("Мои новеллы").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader)
                }
                if visibleStories.isEmpty && (folder != nil || store.data.folders.isEmpty) { Text("Здесь пока тихо.").foregroundStyle(ReplayTheme.muted) }
                LazyVGrid(columns:columns,spacing:10) {
                    if folder == nil {
                        newFolderTile
                        ForEach(store.data.folders) { item in folderTile(item) }
                    }
                    ForEach(visibleStories) { story in
                        Button { path.append(.story(story.id)) } label: {
                            ReplayNovelCardBounds {
                                VStack(alignment:.leading,spacing:5) {
                                    Text(story.title).font(store.pixel(.card)).fixedSize(horizontal:false,vertical:true)
                                        if story.accentHue != nil { RoundedRectangle(cornerRadius:2).fill(store.glassPalette(for:story.id).accent).frame(width:26,height:4).accessibilityLabel("Цвет новеллы") }
                                    let details=[story.era,story.people.indices.contains(story.player) ? story.people[story.player].name : ""] + story.tones
                                    Text(details.filter{ !$0.isEmpty }.joined(separator:" · ")).font(.caption).foregroundStyle(ReplayTheme.muted).lineLimit(1)
                                    Text(story.turns.last?.scene.replacingOccurrences(of:"\n",with:" ") ?? "")
                                        .font(.subheadline).foregroundStyle(ReplayTheme.muted).lineLimit(4)
                                        .frame(maxHeight:.infinity,alignment:.topLeading)
                                    Text("Открыть").font(.caption.bold()).frame(maxWidth:.infinity,minHeight:35)
                                        .background(ReplayTheme.line,in:RoundedRectangle(cornerRadius:ReplayRadius.control))
                                }
                                .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
                                .padding(11)
                            }
                            .replayGlassSurface(radius:ReplayRadius.card)
                        }.buttonStyle(.plain).contextMenu {
                            Button("Вне папок") { store.moveStory(story.id,to:nil) }
                            ForEach(store.data.folders) { item in Button(item.name) { store.moveStory(story.id,to:item.id) } }
                        }
                    }
                }
            }.padding(16)
        }
    }
    private var visibleStories:[Story] {
        store.data.stories.filter { story in folder == nil ? (story.folderId == nil || !store.data.folders.contains(where:{$0.id==story.folderId})) : story.folderId==folder }
    }
    private var newFolderTile:some View {
        Button {
            folderTitle=""
            newFolder=true
        } label:{
            ReplayNovelCardBounds {
                VStack(spacing:8) {
                    Spacer(minLength:0)
                    Image(systemName:"folder.badge.plus").font(.system(size:42,weight:.medium))
                        .foregroundStyle(store.glassPalette.readable)
                    Text("Новая папка").font(store.pixel(.card)).multilineTextAlignment(.center).fixedSize(horizontal:false,vertical:true)
                    Spacer(minLength:0)
                }.frame(maxWidth:.infinity,maxHeight:.infinity).padding(10)
            }.replayGlassSurface(radius:ReplayRadius.card,fresh:true)
        }.buttonStyle(.plain).accessibilityLabel("Новая папка").disabled(store.unreadable)
    }
    private func folderTile(_ item:StoryFolder)->some View {
        let stories=store.data.stories.filter { $0.folderId==item.id }
        return Button { folder=item.id } label:{
            ReplayNovelCardBounds {
                VStack(alignment:.leading,spacing:8) {
                    Text(item.name).font(store.pixel(.card)).lineLimit(2).fixedSize(horizontal:false,vertical:true)
                    if stories.isEmpty {
                        Image(systemName:"folder").font(.system(size:35)).foregroundStyle(store.glassPalette.readable)
                            .frame(maxWidth:.infinity,maxHeight:.infinity)
                    } else {
                        LazyVGrid(columns:[GridItem(.flexible(),spacing:5),GridItem(.flexible(),spacing:5)],spacing:5) {
                            ForEach(Array(stories.prefix(4))) { story in
                                VStack(alignment:.leading,spacing:3) {
                                    Rectangle().fill(store.glassPalette(for:story.id).accent).frame(width:14,height:2)
                                    Text(story.title).font(.system(size:10,weight:.semibold)).lineLimit(2)
                                    Spacer(minLength:0)
                                    HStack(spacing:2) { Rectangle().fill(.white.opacity(0.35)).frame(height:2);Rectangle().fill(.white.opacity(0.15)).frame(height:2) }
                                }.padding(5).frame(maxWidth:.infinity,minHeight:42,alignment:.topLeading)
                                    .replayGlassSurface(radius:5,field:true)
                            }
                        }.frame(maxHeight:.infinity,alignment:.top)
                    }
                    Text("Новелл: \(stories.count)").font(.caption).foregroundStyle(ReplayTheme.muted)
                }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading).padding(11)
            }.replayGlassSurface(radius:ReplayRadius.card)
        }.buttonStyle(.plain).accessibilityLabel("Папка "+item.name+", новелл: \(stories.count)")
    }
    private var libraryHeading: some View {
        Text("Личная библиотека").font(store.pixel(.screen))
            .foregroundStyle(ReplayScreenStyle.readableAccent(store.accent))
            .accessibilityAddTraits(.isHeader)
    }
    private var wordmark: some View { Text("Replay").font(store.pixel(.screen)) }

    private var people: some View {
        ScrollView {
            VStack(alignment:.leading,spacing:13) {
                Text("Персонажи").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader)
                Button { edit=EditLibrary(index:nil,card:Person()) } label:{
                    Text("Новый персонаж").frame(maxWidth:.infinity)
                }.buttonStyle(ReplayButtonStyle(accent:store.accent)).disabled(store.unreadable)
                if store.data.library.isEmpty { Text("Пока нет персонажей.").foregroundStyle(ReplayTheme.muted) }
                LazyVGrid(columns:columns,spacing:10) {
                    ForEach(Array(store.data.library.enumerated()),id:\.offset) { index, person in
                        Button { edit=EditLibrary(index:index,card:person) } label:{ PersonTile(person:person,accent:store.accent) }
                            .buttonStyle(.plain)
                            .contextMenu { Button("Удалить",role:.destructive) { deleting=index; confirmDelete=true } }
                    }
                }
            }.padding(16)
        }
    }
    private var navigation: some View {
        HStack(spacing:4) {
            ForEach(ShelfTab.allCases,id:\.rawValue) { item in
                Button {
                    if reduced { tab=item }
                    else { withAnimation(.easeInOut(duration:0.22)) { tab=item } }
                } label: {
                    PixelTabIcon(tab:item.rawValue)
                        .fill(tab==item ? ReplayScreenStyle.onAccent(store.accent) : .white)
                        .frame(width:24,height:24).frame(maxWidth:.infinity).frame(height:46)
                        .background {
                            if item==tab {
                                RoundedRectangle(cornerRadius:ReplayRadius.control)
                                    .fill(store.accent)
                                    .frame(width:46,height:46)
                                    .matchedGeometryEffect(id:"tab",in:nav)
                            }
                        }
                }.buttonStyle(.plain).accessibilityLabel(item.title)
                    .accessibilityAddTraits(tab==item ? .isSelected : [])
            }
        }.padding(4).frame(maxWidth:432)
            .replayGlassSurface(radius:ReplayRadius.strip)
            .padding(.horizontal,16).padding(.vertical,5).frame(maxWidth:.infinity).background(Color.black.opacity(0.35))
    }
}

/// Keep the shelf's 3:4 silhouette unless a large book title needs more reading height.
private struct ReplayNovelCardBounds: Layout {
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize {
        guard let content=subviews.first else { return .zero }
        let width=proposal.width ?? content.sizeThatFits(.unspecified).width
        let textHeight=content.sizeThatFits(ProposedViewSize(width:width,height:nil)).height
        return CGSize(width:width,height:max(width*4/3,textHeight))
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        subviews.first?.place(at:bounds.origin,anchor:.topLeading,proposal:ProposedViewSize(width:bounds.width,height:bounds.height))
    }
}

struct ReplayButtonStyle: ButtonStyle {
    @Environment(\.replayGlass) private var palette
    var accent: Color? = nil
    func makeBody(configuration:Configuration) -> some View {
        configuration.label.font(.subheadline.weight(.semibold))
            .multilineTextAlignment(.center).padding(.horizontal,10).padding(.vertical,8).frame(minHeight:46)
            .foregroundStyle(accent.map(ReplayScreenStyle.onAccent) ?? .white)
            .background {
                if let accent { ReplayScreenStyle.accentGradient(accent).clipShape(RoundedRectangle(cornerRadius:ReplayRadius.control)) }
                else { RoundedRectangle(cornerRadius:ReplayRadius.control).fill(palette.tone(-20,0.36,0.12)) }
            }
            .opacity(configuration.isPressed ? 0.75 : 1)
    }
}

struct PixelTabIcon: Shape {
    var tab:Int
    func path(in rect:CGRect)->Path {
        let sprites=[
            ["............","............",".####..####.",".#...##...#.",".#...##...#.",".#.#.##.#.#.",".#...##...#.",".#.#.##.#.#.",".#...##...#.",".####..####.",".....##.....","............"],
            ["............","....####....","...######...","...######...","...######...","....####....","............","...######...","..########..",".##########.",".##########.","............"],
            ["............","....####....","..##....##..",".#..#..#..#.",".#..#..#..#.","############",".#..#..#..#.",".#..#..#..#.","..##....##..","....####....","............","............"],
            ["....####....","....####....","..#.####.#..",".##########.",".###....###.","####....####","####....####",".###....###.",".##########.","..#.####.#..","....####....","....####...."]
        ]
        let size=max(1,floor(min(rect.width,rect.height)/12))
        let x=rect.midX-size*6,y=rect.midY-size*6
        var path=Path()
        for (row,line) in sprites[min(3,max(0,tab))].enumerated() {
            for (col,pixel) in line.enumerated() where pixel=="#" {
                path.addRect(CGRect(x:x+CGFloat(col)*size,y:y+CGFloat(row)*size,width:size,height:size))
            }
        }
        return path
    }
}
