import SwiftUI

@main
@MainActor
struct ReplayApp: App {
    @StateObject private var store = ReplayStore()
    var body: some Scene {
        WindowGroup {
            ReplayShelf().environmentObject(store)
                .environment(\.replayGlass,store.glassPalette)
                .environment(\.locale,Locale(identifier:store.data.interfaceLanguage))
                .tint(store.glassPalette.readable).preferredColorScheme(.dark)
        }
    }
}

private enum ReplayRoute: Hashable { case setup, story(String) }
private enum ShelfTab: Int, CaseIterable {
    case library, people, worlds, notes, settings
    var title: String {
        switch self { case .library:"Новеллы"; case .people:"Персонажи"; case .worlds:"Сеттинги"; case .notes:"Заметки"; case .settings:"Настройки" }
    }
    var icon: String {
        switch self { case .library:"book.closed"; case .people:"person.crop.square"; case .worlds:"globe"; case .notes:"note.text"; case .settings:"gearshape" }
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
    @State private var renameFolderID:String?
    @State private var renameFolderTitle=""
    @State private var showRenameFolder=false

    struct EditLibrary: Identifiable {
        var index:Int?
        var card:Person
        var id:Int { index ?? -1 }
    }
    private let columns=[GridItem(.flexible(),spacing:ReplaySpacing.grid),GridItem(.flexible(),spacing:ReplaySpacing.grid)]

    var body: some View {
        NavigationStack(path:$path) {
            Group {
                switch tab {
                case .library: library
                case .people: people
                case .worlds: ReplaySettingLibrary()
                case .notes: ReplayMemoryLibrary()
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
        .alert("Новая папка",isPresented:$newFolder) { TextField("Название",text:$folderTitle);Button("Создать") { _=store.addFolder(folderTitle);folderTitle="" }.disabled(folderTitle.replayTrim.isEmpty);Button("Отмена",role:.cancel){} }
        .alert("Переименовать папку",isPresented:$showRenameFolder) {
            TextField("Название папки",text:$renameFolderTitle)
            Button("Сохранить") {
                guard let id=renameFolderID else {return}
                do {try store.renameFolder(id,name:renameFolderTitle)} catch {store.error=error.localizedDescription}
                renameFolderID=nil
            }.disabled(renameFolderTitle.replayTrim.isEmpty)
            Button("Отмена",role:.cancel) {renameFolderID=nil}
        }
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
        } message:{ Text(verbatim:ReplayL10n.message(store.error ?? "",language:store.data.interfaceLanguage)) }
    }
    private var library: some View {
        ScrollView {
            VStack(alignment:.leading,spacing:16) {
                ViewThatFits(in:.horizontal) {
                    HStack(alignment:.center,spacing:ReplaySpacing.inline) {
                        libraryHeading.fixedSize(horizontal:true,vertical:true)
                        Spacer(minLength:8)
                        wordmark.fixedSize(horizontal:true,vertical:true)
                    }
                    VStack(alignment:.leading,spacing:4) {
                        libraryHeading.fixedSize(horizontal:false,vertical:true)
                        wordmark.frame(maxWidth:.infinity,alignment:.trailing)
                    }
                }.offset(y:-2).padding(ReplaySpacing.card).replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
                VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                    Text("Новая новелла").font(store.pixel(.card)).accessibilityAddTraits(.isHeader)
                    Button { path.append(.setup) } label: { Text("К звёздам и безднам").frame(maxWidth:.infinity) }
                        .buttonStyle(ReplayButtonStyle(accent:store.accent))
                        .disabled(store.unreadable)
                }.frame(maxWidth:.infinity,alignment:.leading)
                    .padding(ReplaySpacing.screen).replayGlassSurface(radius:ReplayRadius.card)
                if let folder {
                    Button { self.folder=nil } label:{ HStack(spacing:ReplaySpacing.inline) { ReplayReaderIcon(glyph:.back,tint:store.glassPalette.readable,glyphSize:20,tapSize:24);Text("Все папки") }.frame(maxWidth:.infinity,alignment:.leading) }.buttonStyle(ReplayButtonStyle()).accessibilityLabel("Назад, все папки")
                    HStack(alignment:.center,spacing:ReplaySpacing.inline) {
                        Text(store.data.folders.first(where:{$0.id==folder})?.name ?? "").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader).frame(maxWidth:.infinity,alignment:.leading)
                        Button { beginRename(folder) } label:{ ReplayReaderIcon(glyph:.pencil,tint:store.glassPalette.readable) }.buttonStyle(.plain).accessibilityLabel("Переименовать папку").disabled(store.unreadable)
                    }.padding(ReplaySpacing.card).replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
                } else {
                    Text("Мои новеллы").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader)
                }
                if visibleStories.isEmpty && (folder != nil || store.data.folders.isEmpty) { Text("Здесь пока тихо.").foregroundStyle(ReplayTheme.muted) }
                LazyVGrid(columns:columns,spacing:ReplaySpacing.grid) {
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
                                        .replayGlassSurface(radius:ReplayRadius.control,field:true)
                                }
                                .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
                                .padding(ReplaySpacing.tile)
                            }
                            .replayGlassSurface(radius:ReplayRadius.card)
                        }.buttonStyle(.plain).contextMenu {
                            Button("Вне папок") { store.moveStory(story.id,to:nil) }
                            ForEach(store.data.folders) { item in Button(item.name) { store.moveStory(story.id,to:item.id) } }
                        }
                    }
                }
            }.padding(ReplaySpacing.screen)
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
                ReplayNewFolderContentBounds {
                    Text("Новая папка").font(store.pixel(.card)).lineLimit(2).fixedSize(horizontal:false,vertical:true)
                        .frame(maxWidth:.infinity,alignment:.leading)
                    GeometryReader { proxy in
                        let side=max(1,min(proxy.size.width,proxy.size.height))
                        ReplayReaderIcon(glyph:.folder,tint:store.glassPalette.readable.opacity(0.62),glyphSize:side,tapSize:side)
                            .offset(x:-side/24,y:side/24)
                            .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.center)
                    }
                }.padding(ReplaySpacing.tile)
            }.replayGlassSurface(radius:ReplayRadius.card,fresh:true)
        }.buttonStyle(.plain).accessibilityLabel("Новая папка").disabled(store.unreadable)
    }
    private func folderTile(_ item:StoryFolder)->some View {
        let stories=store.data.stories.filter { $0.folderId==item.id }
        return Button { folder=item.id } label:{
            ReplayNovelCardBounds {
                VStack(alignment:.leading,spacing:ReplaySpacing.compact) {
                    Text(item.name).font(store.pixel(.card)).lineLimit(2).truncationMode(.tail).fixedSize(horizontal:false,vertical:true)
                    if stories.isEmpty {
                        ReplayReaderIcon(glyph:.folder,tint:store.glassPalette.readable.opacity(0.62),glyphSize:58,tapSize:64)
                            .frame(maxWidth:.infinity,maxHeight:.infinity)
                    } else {
                        ZStack {
                            ForEach(0..<min(3,stories.count),id:\.self) { i in
                                RoundedRectangle(cornerRadius:ReplayRadius.portrait)
                                    .fill(store.glassPalette.tone(0,0.28,0.48).opacity(0.17))
                                    .overlay { RoundedRectangle(cornerRadius:ReplayRadius.portrait).strokeBorder(store.glassPalette.readable.opacity(0.21)) }
                                    .frame(width:64,height:91).rotationEffect(.degrees(Double(i-1)*11))
                                    .offset(x:CGFloat(i-1)*15,y:CGFloat(abs(i-1))*CGFloat(6))
                            }
                            Text("\(stories.count)").font(store.folderCountFont()).foregroundStyle(store.glassPalette.readable)
                                .lineLimit(1).minimumScaleFactor(0.30).allowsTightening(true)
                                .frame(maxWidth:.infinity).padding(.horizontal,4)
                        }.frame(maxWidth:.infinity,maxHeight:.infinity).accessibilityHidden(true)
                    }
                }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading).padding(ReplaySpacing.tile)
            }.replayGlassSurface(radius:ReplayRadius.card)
        }.buttonStyle(.plain).accessibilityLabel(Text("Папка \(item.name), новелл: \(stories.count)"))
            .contextMenu { Button("Переименовать папку") { beginRename(item.id) }.disabled(store.unreadable) }
    }
    private func beginRename(_ id:String) {
        guard let item=store.data.folders.first(where:{$0.id==id}) else {return}
        renameFolderID=id;renameFolderTitle=item.name;showRenameFolder=true
    }
    private var libraryHeading: some View {
        Text("Личная библиотека").font(store.pixel(.screen))
            .foregroundStyle(ReplayScreenStyle.readableAccent(store.accent))
            .accessibilityAddTraits(.isHeader)
    }
    private var wordmark: some View { Text("Replay").font(store.pixel(.screen)) }

    private var people: some View {
        ScrollView {
            VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                Text("Персонажи").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader).frame(maxWidth:.infinity,alignment:.leading).offset(y:-2).padding(ReplaySpacing.card).replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
                Button { edit=EditLibrary(index:nil,card:Person(id:UUID().uuidString)) } label:{
                    Text("Новый персонаж").frame(maxWidth:.infinity)
                }.buttonStyle(ReplayButtonStyle(accent:store.accent)).disabled(store.unreadable)
                if store.data.library.isEmpty { Text("Пока нет персонажей.").foregroundStyle(ReplayTheme.muted) }
                LazyVGrid(columns:columns,spacing:ReplaySpacing.grid) {
                    ForEach(Array(store.data.library.enumerated()),id:\.offset) { index, person in
                        Button { edit=EditLibrary(index:index,card:person) } label:{ PersonTile(person:person,accent:store.accent) }
                            .buttonStyle(.plain)
                            .contextMenu { Button("Удалить",role:.destructive) { deleting=index; confirmDelete=true } }
                    }
                }
            }.padding(ReplaySpacing.screen)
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
                }.buttonStyle(.plain).accessibilityLabel(Text(LocalizedStringKey(item.title)))
                    .accessibilityAddTraits(tab==item ? .isSelected : [])
            }
        }.padding(4).frame(maxWidth:432)
            .replayGlassSurface(radius:ReplayRadius.strip,chrome:true)
            .padding(.horizontal,ReplaySpacing.screen).padding(.vertical,ReplaySpacing.compact).frame(maxWidth:.infinity)
    }
}

/// Keep the silhouette at the optical center of the whole new-folder tile,
/// rather than centering it in the leftover area below the title.
private struct ReplayNewFolderContentBounds:Layout {
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize {
        guard let title=subviews.first else {return .zero}
        let width=proposal.width ?? title.sizeThatFits(.unspecified).width
        let titleHeight=title.sizeThatFits(ProposedViewSize(width:width,height:nil)).height
        // At least 24pt of central icon room; very large Dynamic Type may grow a tile as before.
        let minHeight=2*(titleHeight+ReplaySpacing.compact+12)
        return CGSize(width:width,height:max(minHeight,proposal.height ?? titleHeight+64))
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        guard subviews.count==2 else {return}
        let titleHeight=subviews[0].sizeThatFits(ProposedViewSize(width:bounds.width,height:nil)).height
        subviews[0].place(at:bounds.origin,anchor:.topLeading,proposal:ProposedViewSize(width:bounds.width,height:titleHeight))
        let topRoom=max(0,bounds.height/2-titleHeight-ReplaySpacing.compact)
        let side=max(1,min(58,bounds.width,topRoom*2))
        subviews[1].place(at:CGPoint(x:bounds.midX,y:bounds.midY),anchor:.center,proposal:ProposedViewSize(width:side,height:side))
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
            .multilineTextAlignment(.center).padding(.horizontal,ReplaySpacing.controlHorizontal).padding(.vertical,ReplaySpacing.inline).frame(minHeight:ReplaySpacing.controlHeight)
            .foregroundStyle(accent.map(ReplayScreenStyle.onAccent) ?? .white)
            .background {
                ReplayButtonBackdrop(accent:accent)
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
            ["............","..########..","..#......#..","..#.####.#..","..#......#..","..#.####.#..","..#......#..","..#.####.#..","..#......#..","..######.#..",".......###..","............"],
            ["....####....","....####....","..#.####.#..",".##########.",".###....###.","####....####","####....####",".###....###.",".##########.","..#.####.#..","....####....","....####...."]
        ]
        let size=max(1,floor(min(rect.width,rect.height)/12))
        let x=rect.midX-size*6,y=rect.midY-size*6
        var path=Path()
        for (row,line) in sprites[min(4,max(0,tab))].enumerated() {
            for (col,pixel) in line.enumerated() where pixel=="#" {
                path.addRect(CGRect(x:x+CGFloat(col)*size,y:y+CGFloat(row)*size,width:size,height:size))
            }
        }
        return path
    }
}
