import SwiftUI
import UIKit
import UniformTypeIdentifiers

enum ReplaySpacing {
    static let screen:CGFloat=16
    static let card:CGFloat=16
    static let tile:CGFloat=11
    static let stack:CGFloat=12
    static let grid:CGFloat=10
    static let inline:CGFloat=8
    static let compact:CGFloat=5
    static let controlHorizontal:CGFloat=10
    static let controlHeight:CGFloat=46
    static let iconTarget:CGFloat=44
}
enum ReplayRadius {
    static let card: CGFloat = 16
    static let field: CGFloat = 12
    static let control: CGFloat = 12
    static let portrait: CGFloat = 9
    static let strip: CGFloat = 16
}

enum ReplayScreenStyle {
    static let background = Color(red: 0.082, green: 0.082, blue: 0.082)
    static let panel = Color(red: 0.125, green: 0.125, blue: 0.125)
    static let field = Color(red: 0.065, green: 0.065, blue: 0.065)
    static let line = Color(white: 0.27)
    static let text = Color(white: 0.96)
    static let muted = Color(white: 0.84)
    static let cyan = Color(red: 0.047, green: 0.784, blue: 0.91)

    static func accent(hue: Double, brightness: Double) -> Color {
        if hue == 189, brightness == 91 { return cyan }
        let maxValue = min(1,max(0.1,brightness/100))
        let chroma = maxValue * 0.95
        let segment = min(359,max(0,hue)) / 60
        let secondary = chroma * (1 - abs(segment.truncatingRemainder(dividingBy: 2) - 1))
        let offset = maxValue - chroma
        let channels: (Double, Double, Double)
        switch Int(segment) {
        case 0: channels=(chroma,secondary,0)
        case 1: channels=(secondary,chroma,0)
        case 2: channels=(0,chroma,secondary)
        case 3: channels=(0,secondary,chroma)
        case 4: channels=(secondary,0,chroma)
        default: channels=(chroma,0,secondary)
        }
        return Color(red:channels.0+offset,green:channels.1+offset,blue:channels.2+offset)
    }
    static func accentGradient(_ accent:Color) -> LinearGradient {
        let rgb=accent.replayRGB ?? (0.047,0.784,0.91)
        // The entire gradient stays on the same side of the WCAG luminance threshold as its ink.
        let pole:ReplayGlassColors.RGB = luminance(rgb)>=0.179 ? (1,1,1) : (0,0,0)
        let lighter=ReplayGlassColors.mix(rgb,pole,0.12)
        return LinearGradient(colors:[Color(red:lighter.0,green:lighter.1,blue:lighter.2),accent],startPoint:.topLeading,endPoint:.bottomTrailing)
    }
    static func onAccent(_ accent: Color) -> Color {
        guard let channels=accent.replayRGB else { return .black }
        return luminance(channels) >= 0.179 ? .black : .white
    }
    static func readableAccent(_ accent: Color) -> Color {
        guard let (r,g,b)=accent.replayRGB else { return cyan }
        let target = 4.5 * (0.085 + 0.05)
        for step in 0...50 {
            let frac=Double(step)/50
            let mixed=(r+(1-r)*frac,g+(1-g)*frac,b+(1-b)*frac)
            if luminance(mixed)+0.05 >= target {
                return Color(red:mixed.0,green:mixed.1,blue:mixed.2)
            }
        }
        return .white
    }
    private static func luminance(_ rgb: (Double,Double,Double)) -> Double {
        func linear(_ x: Double) -> Double { x <= 0.04045 ? x/12.92 : pow((x+0.055)/1.055,2.4) }
        return 0.2126*linear(rgb.0)+0.7152*linear(rgb.1)+0.0722*linear(rgb.2)
    }

    static func heading(_ title: String, accent: Color, font: Font) -> some View {
        Text(LocalizedStringKey(title)).textCase(.uppercase)
            .font(font)
            .tracking(0.65)
            .fixedSize(horizontal:false,vertical:true)
            .foregroundStyle(accent)
            .accessibilityAddTraits(.isHeader)
    }

    static func navigationHeading(_ title: String, font: Font) -> some View {
        Text(LocalizedStringKey(title))
            .font(font)
            .fixedSize(horizontal:false,vertical:true)
            .frame(maxWidth:.infinity,alignment:.leading)
            .offset(y:-2)
            .padding(ReplaySpacing.card)
            .replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
            .accessibilityAddTraits(.isHeader)
    }

    static func filename(_ title: String, fallback: String) -> String {
        let forbidden = CharacterSet(charactersIn: "/\\:\n\r\u{0000}")
        let result = title.components(separatedBy: forbidden).joined(separator: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        return result.isEmpty ? fallback : String(result.prefix(100))
    }
}

struct ReplayGlassPalette: Equatable {
    var hue:Double=189
    var brightness:Double=91
    var monochrome:Bool=false
    var accent:Color {monochrome ? Color(white:min(1,max(0.1,brightness/100))) : ReplayScreenStyle.accent(hue:hue,brightness:brightness)}
    var readable:Color {ReplayScreenStyle.readableAccent(accent)}
    var strength:Double {ReplayGlassColors.strength(brightness)}
    func tone(_ shift:Double,_ saturation:Double,_ light:Double)->Color {
        let rgb=ReplayGlassColors.hsl(hue+shift,monochrome ? 0 : saturation,light)
        return Color(red:rgb.0,green:rgb.1,blue:rgb.2)
    }
}
private struct ReplayGlassKey: EnvironmentKey {
    static let defaultValue=ReplayGlassPalette()
}
extension EnvironmentValues {
    var replayGlass:ReplayGlassPalette {
        get {self[ReplayGlassKey.self]}
        set {self[ReplayGlassKey.self]=newValue}
    }
}
// Cached fixed-seed grayscale texture, at two samples per logical point.
// Unlike sparse dark-only vector speckles, this contains both light and dark
// samples: the luminance dither breaks up visible 8-bit gradient steps, while
// the larger-scale glow colors and upper scrim are preserved.
private struct ReplayBackdropNoise:View {
    private static let tile:UIImage = {
        let side=512
        var state:UInt32=0x5EED_2026
        var bytes=[UInt8](repeating:128,count:side*side)
        for i in bytes.indices {
            state ^= state << 13; state ^= state >> 17; state ^= state << 5
            let sample=Int(state & 255)
            // Centered distribution with enough amplitude to remain visible on dark colors.
            bytes[i]=UInt8(46+sample*164/255)
        }
        let data=Data(bytes)
        guard let provider=CGDataProvider(data:data as CFData),
              let image=CGImage(width:side,height:side,bitsPerComponent:8,bitsPerPixel:8,
                                bytesPerRow:side,space:CGColorSpaceCreateDeviceGray(),
                                bitmapInfo:CGBitmapInfo(rawValue:0),provider:provider,
                                decode:nil,shouldInterpolate:false,intent:.defaultIntent)
        else { return UIImage() }
        return UIImage(cgImage:image,scale:2,orientation:.up)
    }()
    var body:some View {
        Image(uiImage:Self.tile)
            .resizable(resizingMode:.tile)
            .interpolation(.none)
            .opacity(0.66)
            .mask {
                LinearGradient(stops:[.init(color:.white.opacity(0.40),location:0),
                                      .init(color:.white.opacity(0.70),location:0.50),
                                      .init(color:.white,location:0.90)],startPoint:.top,endPoint:.bottom)
            }
            .blendMode(.overlay)
            .allowsHitTesting(false).accessibilityHidden(true)
    }
}
struct ReplayGlassBackground:View {
    @Environment(\.replayGlass) private var palette
    var body:some View {
        GeometryReader { proxy in
            let radius=max(proxy.size.width,proxy.size.height)
            ZStack {
                LinearGradient(stops:[.init(color:palette.monochrome ? Color(white:0.027) : Color(red:0.020,green:0.027,blue:0.031),location:0),
                                      .init(color:palette.tone(-20,0.52,0.07),location:0.54),
                                      .init(color:palette.tone(0,0.47,0.09),location:1)],startPoint:.top,endPoint:.bottom)
                RadialGradient(colors:[palette.tone(0,0.60,0.29).opacity(0.75*palette.strength),.clear],center:.bottom,startRadius:0,endRadius:radius*0.78)
                RadialGradient(colors:[palette.tone(-20,0.54,0.26).opacity(0.32*palette.strength),.clear],center:.init(x:0,y:0.86),startRadius:0,endRadius:radius*0.60)
                RadialGradient(colors:[palette.tone(20,0.54,0.26).opacity(0.32*palette.strength),.clear],center:.init(x:1,y:0.90),startRadius:0,endRadius:radius*0.60)
                RadialGradient(colors:[palette.tone(-20,0.80,0.47).opacity(0.22*palette.strength),.clear],center:.bottomLeading,startRadius:0,endRadius:radius*0.38)
                RadialGradient(colors:[palette.tone(20,0.80,0.47).opacity(0.24*palette.strength),.clear],center:.bottomTrailing,startRadius:0,endRadius:radius*0.38)
                // Contrast scrim maintains readability even when the broad and corner glows overlap.
                Color.black.opacity(0.45)
                // Deep analogous upper tint: the lower accent glow and rim remain untouched.
                LinearGradient(stops:[.init(color:palette.tone(65,0.62,0.020).opacity(0.95),location:0),
                                      .init(color:palette.tone(65,0.62,0.030).opacity(0.86),location:0.28),
                                      .init(color:palette.tone(55,0.55,0.045).opacity(0.58),location:0.50),
                                      .init(color:.clear,location:0.72),.init(color:.clear,location:1)],startPoint:.top,endPoint:.bottom)
                // Narrow luminous rim at the outer edge only. The glow remains behind the safe-area footer.
                ReplayBottomRim().strokeBorderProxy(palette:palette)
                // Dither the finished backdrop, including the rim's soft falloff, not the content.
                ReplayBackdropNoise()
            }.compositingGroup()
        }.ignoresSafeArea().accessibilityHidden(true).allowsHitTesting(false)
    }
}
// Soft mirrored crescents and inner curved light follow both bottom corners instead of running
// uniformly across the entire edge. The palette uses the same analogous color values.
private struct ReplayBottomRim:Shape {
    func path(in rect:CGRect)->Path {
        var path=Path()
        let bottom=max(0,rect.maxY-2), w=rect.width, h=rect.height
        path.move(to:CGPoint(x:rect.minX+w*0.18,y:bottom))
        path.addCurve(to:CGPoint(x:rect.maxX-23,y:bottom),control1:CGPoint(x:rect.minX+w*0.51,y:bottom),control2:CGPoint(x:rect.maxX-w*0.12,y:bottom))
        path.addQuadCurve(to:CGPoint(x:rect.maxX-2,y:bottom-23),control:CGPoint(x:rect.maxX-2,y:bottom))
        path.addLine(to:CGPoint(x:rect.maxX-2,y:max(rect.minY,bottom-h*0.22)))
        // Stroke a single symmetric compound path, so the shared bottom section is painted once.
        var symmetric=path
        symmetric.addPath(path,transform:CGAffineTransform(a:-1,b:0,c:0,d:1,tx:rect.minX+rect.maxX,ty:0))
        return symmetric
    }
    func strokeBorderProxy(palette:ReplayGlassPalette)->some View {
        let colors=[palette.tone(-20,0.90,0.57),palette.tone(0,0.9,0.72),palette.tone(20,0.90,0.57)]
        let gradient=LinearGradient(colors:colors,startPoint:.leading,endPoint:.trailing)
        return GeometryReader { proxy in
            let radius=max(proxy.size.width,proxy.size.height)
            ZStack {
                ReplayCornerCrescent()
                    .fill(gradient).blur(radius:31).opacity(0.30)
                self.stroke(gradient,lineWidth:12).blur(radius:24).opacity(0.48)
                self.stroke(gradient,lineWidth:5).blur(radius:6).opacity(0.63)
                self.stroke(gradient,lineWidth:1.55).opacity(0.88)
            }
            .mask {
                // Both corners use the original radial falloff. Split the two identical masks at
                // the center rather than alpha-compositing them, preventing a double-bright seam.
                ZStack {
                    RadialGradient(colors:[.white,.white.opacity(0.7),.clear],center:.bottomLeading,startRadius:0,endRadius:radius*0.57)
                        .mask { HStack(spacing:0) { Rectangle().fill(Color.white); Rectangle().fill(Color.clear) } }
                    RadialGradient(colors:[.white,.white.opacity(0.7),.clear],center:.bottomTrailing,startRadius:0,endRadius:radius*0.57)
                        .mask { HStack(spacing:0) { Rectangle().fill(Color.clear); Rectangle().fill(Color.white) } }
                }
            }
            .clipped()
        }.allowsHitTesting(false)
    }
}
private struct ReplayCornerCrescent:Shape {
    func path(in rect:CGRect)->Path {
        let w=rect.width, h=rect.height, x=rect.minX, y=rect.minY
        var p=Path()
        p.move(to:CGPoint(x:x+w*0.27,y:y+h))
        p.addLine(to:CGPoint(x:x+w-24,y:y+h))
        p.addQuadCurve(to:CGPoint(x:x+w,y:y+h-24),control:CGPoint(x:x+w,y:y+h))
        p.addLine(to:CGPoint(x:x+w,y:y+h*0.72))
        // Broad dark ellipse masks the center, leaving an asymmetric narrow accent crescent.
        p.addCurve(to:CGPoint(x:x+w*0.27,y:y+h),control1:CGPoint(x:x+w*0.94,y:y+h*0.95),control2:CGPoint(x:x+w*0.67,y:y+h*0.975))
        p.closeSubpath()
        // The mirrored crescent follows the reverse traversal, keeping the same winding
        // direction as the original so overlapping fills are a union, not a cut-out.
        p.move(to:CGPoint(x:x+w*0.73,y:y+h))
        p.addCurve(to:CGPoint(x:x,y:y+h*0.72),control1:CGPoint(x:x+w*0.33,y:y+h*0.975),control2:CGPoint(x:x+w*0.06,y:y+h*0.95))
        p.addLine(to:CGPoint(x:x,y:y+h-24))
        p.addQuadCurve(to:CGPoint(x:x+24,y:y+h),control:CGPoint(x:x,y:y+h))
        p.addLine(to:CGPoint(x:x+w*0.73,y:y+h))
        p.closeSubpath()
        return p
    }
}
struct ReplayHuePalette:View {
    @Binding var hue:Double
    var body:some View {
        VStack(spacing:8) {
            LinearGradient(colors:(0...6).map { Color(hue:Double($0)/6,saturation:0.9,brightness:0.95) },startPoint:.leading,endPoint:.trailing)
                .clipShape(Capsule()).frame(height:7).accessibilityHidden(true)
            Slider(value:$hue,in:0...359,step:1).accessibilityLabel("Оттенок акцента")
            HStack(spacing:6) {
                ForEach([0.0,35,60,120,189,245,285,325],id:\.self) { value in
                    Button {hue=value} label:{
                        Circle().fill(ReplayScreenStyle.accent(hue:value,brightness:90))
                            .frame(width:22,height:22)
                            .overlay { Circle().strokeBorder(.white.opacity(abs(hue-value)<2 ? 0.95 : 0.2),lineWidth:abs(hue-value)<2 ? 2 : 1) }
                            .frame(maxWidth:.infinity,minHeight:32)
                    }.buttonStyle(.plain).accessibilityLabel("Оттенок \(Int(value))°")
                }
            }
        }
    }
}
struct ReplayRelatedPalette:View {
    let palette:ReplayGlassPalette
    private var related:[(label:String,color:Color)] {
        let strength=palette.strength
        let rgb=palette.accent.replayRGB ?? (0.047,0.784,0.91)
        let light=ReplayGlassColors.mix(rgb,(1,1,1),0.34)
        return [
            ("Фон",palette.tone(0,0.47,0.07*strength)),
            ("−20°",palette.tone(-20,0.54,0.26*strength)),
            ("+20°",palette.tone(20,0.54,0.26*strength)),
            ("Акцент",palette.accent),
            ("Светлый",Color(red:light.0,green:light.1,blue:light.2))
        ]
    }
    var body:some View {
        VStack(alignment:.leading,spacing:6) {
            Text("Родственные оттенки").font(.caption).foregroundStyle(ReplayTheme.muted)
            HStack(spacing:6) {
                ForEach(Array(related.enumerated()),id:\.offset) { _, swatch in
                    VStack(spacing:4) {
                        RoundedRectangle(cornerRadius:ReplayRadius.portrait)
                            .fill(swatch.color).frame(height:34)
                            .overlay { RoundedRectangle(cornerRadius:ReplayRadius.portrait).strokeBorder(Color.white.opacity(0.20)) }
                        Text(LocalizedStringKey(swatch.label)).font(.caption2).lineLimit(1).minimumScaleFactor(0.8)
                    }.frame(maxWidth:.infinity)
                        .accessibilityLabel(Text(LocalizedStringKey(swatch.label)))
                }
            }
        }
        .accessibilityElement(children:.contain)
    }
}
// Stable, fine-grained matte texture. Two vector paths are drawn once per surface;
// no random frame-to-frame flicker, animation, or screen capture.
struct ReplayFrostGrain:View {
    var strength:Double=1
    var body:some View {
        Canvas { context,size in
            var pale=Path(), dark=Path()
            let columns=max(1,Int(size.width/5)),rows=max(1,Int(size.height/5))
            for y in 0..<rows {
                for x in 0..<columns {
                    let seed=(x*73+y*131+(x*y)*17)%11
                    if seed<4 {
                        let dx=CGFloat(seed%3),dy=CGFloat((x+y)%3)
                        pale.addRect(CGRect(x:CGFloat(x)*5+dx,y:CGFloat(y)*5+dy,width:1,height:1))
                    } else if seed>7 {
                        dark.addRect(CGRect(x:CGFloat(x)*5+CGFloat(seed%3),y:CGFloat(y)*5+1,width:1,height:1))
                    }
                }
            }
            context.fill(pale,with:.color(.white.opacity(0.055*strength)))
            context.fill(dark,with:.color(.black.opacity(0.09*strength)))
        }.allowsHitTesting(false).accessibilityHidden(true)
    }
}
private struct ReplayGlassSurface: ViewModifier {
    @Environment(\.replayGlass) private var palette
    @Environment(\.accessibilityReduceTransparency) private var reducedTransparency
    let radius:CGFloat
    let fresh:Bool
    let field:Bool
    let chrome:Bool
    let upper:Bool
    let translucent:Bool
    func body(content:Content)->some View {
        let shape=RoundedRectangle(cornerRadius:radius)
        content.background {
            ZStack {
                if reducedTransparency {
                    shape.fill(palette.tone(-20,0.22,0.11))
                } else {
                    // Material actually samples and blurs the layer beneath. On surfaces with
                    // text, a restrained amount and a contrast scrim keep the color correction.
                    shape.fill(.ultraThinMaterial).opacity(translucent ? (field ? 0.08 : 0.16) : upper ? 0.30 : chrome ? 0.60 : field ? 0.10 : 0.19)
                    shape.fill(Color.black.opacity(translucent ? (field ? 0.19 : 0.09) : upper ? 0.64 : chrome ? 0.58 : field ? 0.46 : 0.29))
                }
                shape.fill(LinearGradient(colors:[palette.tone(0,0.38,0.62).opacity(translucent ? 0.045 : upper ? 0.07 : field ? 0.065 : fresh ? 0.21 : 0.12),
                                                  palette.tone(upper ? 65 : -20,0.27,0.37).opacity(translucent ? 0.035 : upper ? 0.04 : field ? 0.065 : 0.09)],startPoint:.topLeading,endPoint:.bottomTrailing))
                ReplayFrostGrain(strength:chrome ? 1.35 : 1).clipShape(shape)
            }
        }.overlay {
            shape.strokeBorder(LinearGradient(colors:[palette.tone(0,0.38,0.82).opacity(fresh ? 0.42 : chrome ? 0.31 : 0.21),
                                                       palette.tone(20,0.25,0.62).opacity(fresh ? 0.30 : chrome ? 0.22 : 0.12)],startPoint:.topLeading,endPoint:.bottomTrailing))
                .allowsHitTesting(false)
        }
    }
}
extension View {
    func replayGlassSurface(radius:CGFloat=ReplayRadius.card,fresh:Bool=false,field:Bool=false,chrome:Bool=false,upper:Bool=false,translucent:Bool=false)->some View {
        modifier(ReplayGlassSurface(radius:radius,fresh:fresh,field:field,chrome:chrome,upper:upper,translucent:translucent))
    }
}
struct ReplayButtonBackdrop:View {
    var accent:Color?
    var body: some View {
        if let accent {
            ZStack {
                ReplayScreenStyle.accentGradient(accent)
                ReplayFrostGrain(strength:0.65)
            }.clipShape(RoundedRectangle(cornerRadius:ReplayRadius.control))
        } else {
            Color.clear.replayGlassSurface(radius:ReplayRadius.control,field:true)
        }
    }
}
struct ReplayScreenCard<Content: View>: View {
    private let content: Content
    private let tint: Color?
    @Environment(\.replayGlass) private var palette
    init(tint: Color? = nil, @ViewBuilder content: () -> Content) {
        self.tint = tint
        self.content = content()
    }
    var body: some View {
        VStack(alignment: .leading, spacing: ReplaySpacing.stack) { content }
            .padding(ReplaySpacing.card)
            .frame(maxWidth: .infinity, alignment: .leading)
            .replayGlassSurface(radius:ReplayRadius.card,fresh:tint != nil)
    }
}

private extension Color {
    var replayRGB: (Double,Double,Double)? {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard UIColor(self).getRed(&r, green: &g, blue: &b, alpha: &a) else { return nil }
        return (Double(r),Double(g),Double(b))
    }
    // A restrained field tint keeps the prose contrast while marking the new turn.
    func overlayTint(_ tint: Color) -> Color {
        guard let (r,g,b)=replayRGB, let (ar,ag,ab)=tint.replayRGB else { return self }
        return Color(red:0.84*r+0.16*ar,green:0.84*g+0.16*ag,blue:0.84*b+0.16*ab)
    }
}

struct ReplayScreenPill: ButtonStyle {
    @Environment(\.replayGlass) private var palette
    var accent: Color
    var ink: Color = .black
    var primary = false
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.subheadline.weight(.semibold))
            .multilineTextAlignment(.center)
            .lineLimit(nil)
            .foregroundStyle(primary ? ink : ReplayScreenStyle.text)
            .padding(.horizontal, ReplaySpacing.controlHorizontal)
            .padding(.vertical, ReplaySpacing.inline)
            .frame(maxWidth: .infinity, minHeight: ReplaySpacing.controlHeight)
            .background { ReplayButtonBackdrop(accent:primary ? accent : nil) }
            .clipShape(RoundedRectangle(cornerRadius: ReplayRadius.control))
            .overlay {
                RoundedRectangle(cornerRadius: ReplayRadius.control)
                    .strokeBorder(primary ? .clear : ReplayScreenStyle.line)
                    .allowsHitTesting(false)
            }
            .opacity(configuration.isPressed ? 0.75 : 1)
    }
}

enum ReplayReaderGlyph {
    case gear, insert, send, question, regenerate, branch, wand, pencil, plus, folder, close, person, globe, document, export, trash, palette, back, up, down
    var cells: [String] {
        switch self {
        case .gear: ["....##....", ".#..##..#.", "###.##.###", ".########.", "..##..##..", "###....###",
                     "###....###", "..##..##..", ".########.", "###.##.###", ".#..##..#.", "....##...."]
        case .insert: ["...#####..", "...#...#..", "...#...#..", "...#...#..", ".#####.#..",
                       ".#...#.#..", ".#...###..", ".#...#....", ".#####...."]
        case .send: [".........#", ".......###", ".....####.", "...#####..", ".######...", "#####.#...",
                     "...##.#...", "....#.#...", "....##....", "....#....."]
        case .regenerate: ["............","....####....","..###..##...",".##......#..","####.....##.",".###.....##.",
                           ".........##.","..#......##.","..##...###..","...#####....","............","............"]
        case .branch: ["............",".......###..",".......#.#..",".......###..",".......#....","......#.....",
                       "....##......","...#####....","...#...###..","..###..#.#..","..#.#..###..","..###......."].reversed().map { String($0.reversed()) }
        case .back: ["............","....##......","...##.......","..##........",".##.........","###########.","###########.",".##.........","..##........","...##.......","....##......","............"]
        case .up: [".....##.....","....####....","...######...","..###..###..",".###....###.",".....##.....",".....##.....",".....##.....",".....##.....",".....##.....",".....##.....","............"]
        case .down: ["............",".....##.....",".....##.....",".....##.....",".....##.....",".....##.....",".....##.....",".###....###.","..###..###..","...######...","....####....",".....##....."]
        case .folder: ["............",".#####......",".#...#......",".#...#######",".#.........#",".#.........#",".#.........#",".#.........#",".#.........#",".###########","............","............"]
        case .close: [".##......##.","..##....##..","...##..##...","....####....",".....##.....","....####....","...##..##...","..##....##..",".##......##."]
        case .person: ["....####....","...######...","...######...","...######...","....####....","............","....####....","...######...","..########..",".##########.","............","............"]
        case .globe: ["............","....####....","..##....##..",".#..#..#..#.",".#..#..#..#.","############",".#..#..#..#.",".#..#..#..#.","..##....##..","....####....","............","............"]
        case .document: ["..######....","..#....##...","..#....###..","..#......#..","..######.#..","..#......#..","..######.#..","..#......#..","..######.#..","..#......#..","..########..","............"]
        case .export: [".....##.....",".....##.....",".....##.....",".....##.....","..#..##..#..","...######...","....####....",".....##.....",".#........#.",".#........#.",".##########.","............"]
        case .trash: ["....####....","....#..#....",".##########.","..#......#..","..#.#..#.#..","..#.#..#.#..","..#.#..#.#..","..#.#..#.#..","..#......#..","..########..","............","............"]
        case .palette: ["....####....","..##....##..",".#..##....#.",".#........#.","##.#....#.##","##.........#",".#..###..##.",".#..#..###..","..##.#......","....##......","............","............"]
        case .plus: ["............",".....##.....",".....##.....",".....##.....",".....##.....",".##########.",".##########.",".....##.....",".....##.....",".....##.....",".....##.....","............"]
        case .pencil: ["......##..", ".....####.", "....####..", "...####...", "..####....", ".####.....", ".###......", ".#........", "..........", ".........."]
        case .wand: ["......#.....",".....###....","......#..#..","...#....###.",".........#..",".......#....","......##....",".....##.....","....##......","...##.......","..##........","............"]
            .map { String($0.reversed()) }
        case .question: ["..####..", ".##..##.", ".....##.", "....##..", "...##...", "...##...", "........", "...##..."]
        }
    }
}

struct ReplayReaderIcon: View {
    var glyph: ReplayReaderGlyph
    var tint: Color
    var glyphSize: CGFloat = 24
    var tapSize: CGFloat = ReplaySpacing.iconTarget
    var body: some View {
        Canvas { context, size in
            let rows = glyph.cells
            let pixel = min(size.width, size.height) / 12
            let columns = rows.map(\.count).max() ?? 1
            let left = (size.width - CGFloat(columns) * pixel) / 2
            let top = (size.height - CGFloat(rows.count) * pixel) / 2
            var path = Path()
            for (y, row) in rows.enumerated() {
                for (x, cell) in row.enumerated() where cell == "#" {
                    path.addRect(CGRect(x: left + CGFloat(x) * pixel, y: top + CGFloat(y) * pixel, width: pixel, height: pixel))
                }
            }
            context.fill(path, with: .color(tint))
        }
        .frame(width:glyphSize,height:glyphSize)
        .frame(width:tapSize,height:tapSize)
        .contentShape(Rectangle())
        .accessibilityHidden(true)
    }
}

struct ReplayScreenDocument: FileDocument {
    static let markdown = UTType("net.daringfireball.markdown") ?? UTType(filenameExtension: "md") ?? .plainText
    static var readableContentTypes: [UTType] { [.plainText, .json, Self.markdown] }
    var data: Data

    init(data: Data) { self.data = data }
    init(text: String) { self.data = Data(text.utf8) }
    init(configuration: ReadConfiguration) throws {
        guard let data = configuration.file.regularFileContents else {
            throw CocoaError(.fileReadCorruptFile)
        }
        self.data = data
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

enum ReplayL10n {
    static func text(_ russian:String,language:String)->String {
        guard language != "ru",
              let path=Bundle.main.path(forResource:language,ofType:"lproj"),
              let bundle=Bundle(path:path) else {return russian}
        return bundle.localizedString(forKey:russian,value:russian,table:"Localizable")
    }

    /// Interpolated HTTP errors are dynamic strings, not LocalizedStringKey literals.
    static func message(_ russian:String,language:String)->String {
        let prefix="Провайдер вернул HTTP "
        if russian.hasPrefix(prefix),russian.hasSuffix("."),
           let code=Int64(russian.dropFirst(prefix.count).dropLast()) {
            return String(format:text("Провайдер вернул HTTP %lld.",language:language),code)
        }
        return text(russian,language:language)
    }
}
struct ReplayLanguagePicker:View {
    let title:LocalizedStringKey
    @Binding var language:String
    var body:some View {
        Picker(title,selection:$language) {
            Text(verbatim:"Русский").tag("ru")
            Text(verbatim:"English").tag("en")
            Text(verbatim:"Deutsch").tag("de")
        }.pickerStyle(.menu)
            .frame(maxWidth:.infinity,alignment:.leading)
            .padding(.horizontal,ReplaySpacing.controlHorizontal)
            .frame(minHeight:ReplaySpacing.controlHeight)
            .replayGlassSurface(radius:ReplayRadius.field,field:true)
    }
}
