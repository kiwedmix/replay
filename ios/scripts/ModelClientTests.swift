import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

@main struct ModelClientTests {
    static func main() async throws {
        let c=ModelConfig(provider:"Gemini",model:"fixture",key:"fake-key")
        let demo=ModelConfig(provider:"Демо",model:"",key:"")
        let person=Person(name:"Мира",avatar:"AA==")
        let story=Story(title:"Порт",era:"1900",world:"Маяк",people:[person],player:0)
        let noIO:ModelClient.Transport={ _ in preconditionFailure("Demo made a request") }
        let first=try await ModelClient.generateOpening(demo,title:story.title,era:story.era,world:story.world,
                                                        people:story.people,player:person,transport:noIO)
        precondition(first.contains("Мира"))
        let opening=try await ModelClient.opening(demo,story:story,first:first,transport:noIO)
        precondition(opening.scene==first && opening.options.count==4)
        let result=try await ModelClient.next(c,story:story,answer:"Посмотреть вокруг") { request in
            precondition(request.url?.host=="generativelanguage.googleapis.com")
            precondition(request.url?.path=="/v1beta/openai/chat/completions")
            precondition(request.value(forHTTPHeaderField:"Authorization")=="Bearer fake-key")
            let payload=String(decoding:request.httpBody ?? Data(),as:UTF8.self)
            precondition(!payload.contains("avatar") && !payload.contains("fake-key"))
            return try response(["action_prose":"Мира осмотрелась.\n\nЗадержала взгляд на маяке.","reaction_prose":"Маяк погас.","options":["А","Б","В","Г"]])
        }
        precondition(result.scene=="Мира осмотрелась.\n\nЗадержала взгляд на маяке.\n\nМаяк погас.")
        do {
            _=try await ModelClient.next(c,story:story,answer:"Осмотреться") { _ in
                try response(["action_prose":"Только действие.","options":["А","Б","В","Г"]])
            }
            preconditionFailure("Missing reaction accepted")
        } catch is ModelClient.Failure { }
        let analyzed=try await ModelClient.analyze(c,person:Person(notes:"Бережёт письма.")) { _ in
            try response(["name":"Мира","age":"17","traits":"Бережлива."])
        }
        precondition(analyzed.name=="Мира" && analyzed.age.isEmpty && analyzed.traits=="Бережлива.")
        let guess=try await ModelClient.analyze(demo,person:Person(notes:"Её зовут Лада, ей 27 лет. По профессии картограф. Она боится открытой воды."),transport:noIO)
        precondition(guess.name=="Лада" && guess.age=="27" && guess.job=="картограф" && guess.traits.contains("боится"))
        print("iOS replay model fixtures passed: Demo offline, known Gemini route, two parts in order, and age validation.")
    }
    static func response(_ payload:[String:Any])throws->(Data,Int) {
        let raw=String(decoding:try JSONSerialization.data(withJSONObject:payload),as:UTF8.self)
        return (try JSONSerialization.data(withJSONObject:["choices":[["message":["content":raw]]]]),200)
    }
}
