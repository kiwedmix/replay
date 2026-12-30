import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

@main struct ModelClientTests {
    static func main() async throws {
        let c=ModelConfig(provider:"Gemini",model:"fixture",key:"fake-key")
        precondition(ModelClient.canRetryGeneration(URLError(.cannotConnectToHost)))
        precondition(!ModelClient.canRetryGeneration(URLError(.timedOut)))
        precondition(!ModelClient.canRetryGeneration(ModelClient.Failure.message("Лимит запросов исчерпан. Попробуй позже или выбери другую модель.")))
        precondition(ModelClient.canRetryGeneration(ModelClient.Failure.message("Модель вернула ответ не в том формате.")))

        let demo=ModelConfig(provider:"Демо",model:"",key:"")
        let person=Person(name:"Мира",avatar:"AA==")
        let story=Story(title:"Порт",era:"1900",world:"Маяк",people:[person],player:0)
        let noIO:ModelClient.Transport={ _ in preconditionFailure("Demo made a request") }
        let first=try await ModelClient.generateOpening(demo,title:story.title,era:story.era,world:story.world,
                                                        people:story.people,player:person,transport:noIO)
        precondition(first.contains("Мира"))
        let opening=try await ModelClient.opening(demo,story:story,first:first,transport:noIO)
        precondition(opening.scene==first && opening.options.count==4)
        var german=Story(title:"Glocken",people:[person,Person(name:"Lenz",languages:["en"])],player:0,language:"de")
        let germanPost=try await ModelClient.opening(demo,story:german,first:"**Die Glocke läutet.**",transport:noIO)
        precondition(germanPost.scene=="**Die Glocke läutet.**" && germanPost.options[0]=="Sich leise umsehen")
        german.turns=[germanPost]
        let mixed=try await ModelClient.next(demo,story:german,answer:"Спросить: «Where is the lighthouse?»",transport:noIO)
        precondition(mixed.scene.contains("spricht") && mixed.scene.contains("Where is the lighthouse?") && mixed.scene.contains("Tell me what you need here."))
        let germanIntro=try await ModelClient.generateOpening(demo,title:german.title,era:"",world:"",people:german.people,
                                                            player:person,language:"de",transport:noIO)
        precondition(germanIntro.contains("Am Abend"))
        let testOptions=["Warten","Rufen","Gehen","Horchen"]
        let authored=try await ModelClient.next(c,story:german,answer:"Сказать: «Stay here.»") { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let messages=outer?["messages"] as? [[String:String]]
            let system=messages?.first?["content"] ?? ""
            let raw=Data((messages?.last?["content"] ?? "").utf8)
            let json=try JSONSerialization.jsonObject(with:raw) as? [String:Any]
            let context=json?["context"] as? [String:Any]
            precondition(context?["language"] as? String=="de" && system.contains("Deutsch (de)") && system.contains("не переводи"))
            let cards=context?["people"] as? [[String:Any]]
            precondition(cards?.last?["languages"] as? [String]==["en"])
            return try response(["action_prose":"Mira spricht.\n\n— Stay here.","reaction_prose":"Lenz bleibt an der Tür.","options":testOptions])
        }
        precondition(authored.scene.contains("Stay here.") && authored.options==testOptions)
        // Official plan usage is always a completed SSE response, never a
        // Chat Completions/private endpoint or server-stored conversation.
        let plan=ModelConfig(provider:"ChatGPT",model:"fixture-slug",key:"mock-local-oauth")
        let planTurn=try await ModelClient.next(plan,story:german,answer:"Сказать: «Stay here.»") { request in
            precondition(request.url?.absoluteString=="https://api.openai.com/v1/responses")
            precondition(request.httpMethod=="POST" && request.value(forHTTPHeaderField:"Authorization")=="Bearer mock-local-oauth")
            let body=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            precondition(body?["model"] as? String=="fixture-slug" && body?["store"] as? Bool==false && body?["stream"] as? Bool==true)
            precondition((body?["instructions"] as? String)?.contains("Канон важнее тона и драматизма")==true && body?["messages"]==nil && body?["max_tokens"]==nil && body?["max_output_tokens"]==nil && body?["previous_response_id"]==nil)
            let input=body?["input"] as? [[String:String]]
            precondition(input?.count==1 && input?.first?["role"]=="user")
            return try planSSE(["action_prose":"Mira spricht.\n\n— Stay here.","reaction_prose":"Lenz bleibt an der Tür.","options":testOptions])
        }
        precondition(planTurn.scene.contains("Stay here.") && planTurn.options==testOptions)
        let canonical:[String:Any]=["type":"response.completed","response":["status":"completed","output":[["type":"reasoning"],["type":"message","content":[["type":"output_text","text":"Привет, Astra!"]]]]]]
        let canonicalData=Data(("data: "+String(decoding:try JSONSerialization.data(withJSONObject:canonical),as:UTF8.self)+"\r\n\r\n").utf8)
        let canonicalResult=try ModelClient.completedChatGPTText(canonicalData)
        precondition(canonicalResult=="Привет, Astra!")
        let namedData=Data(("\u{FEFF}: heartbeat\r\n\r\nevent: response.completed\r\n"+String(decoding:canonicalData,as:UTF8.self)).utf8)
        let namedResult=try ModelClient.completedChatGPTText(namedData)
        precondition(namedResult==canonicalResult)
        let overhead=String(repeating:":"+String(repeating:"x",count:900_000)+"\n\n",count:3)
        let verboseData=Data(overhead.utf8)+canonicalData
        let verboseResult=try ModelClient.completedChatGPTText(verboseData)
        precondition(verboseResult==canonicalResult)
        do {
            _=try ModelClient.completedChatGPTText(Data(repeating:32,count:8_388_609))
            preconditionFailure("Unbounded wire accepted")
        } catch is ModelClient.Failure { }
        let longAction="Mira beobachtet die Tür.\n\n"+String(repeating:"Sie wartet. ",count:1000).trimmingCharacters(in:.whitespacesAndNewlines)
        let longReaction=Array(repeating:"Die Lampen flackern.",count:12).joined(separator:"\n\n")
        var longAutomatic=german
        longAutomatic.minResponseWords=0;longAutomatic.maxResponseWords=0
        let longTurn=try await ModelClient.next(plan,story:longAutomatic,answer:"Wait") { _ in
            try planSSE(["action_prose":longAction,"reaction_prose":longReaction,"options":testOptions])
        }
        precondition(longTurn.scene==longAction+"\n\n"+longReaction)
        longAutomatic.turns.append(longTurn)
        let longerReaction=longReaction+"\n\nDie Tür öffnet sich."
        let longRegen=try await ModelClient.regenerate(c,story:longAutomatic) { _ in
            try response(["action_prose":longAction,"reaction_prose":longerReaction,"options":testOptions])
        }
        precondition(longRegen.scene==longAction+"\n\n"+longerReaction)
        let longOpening=try await ModelClient.generateOpening(c,title:"Long",era:"",world:"",people:[person],player:person) { _ in
            try response(["scene":longAction])
        }
        precondition(longOpening==longAction)

        try await ModelClient.check(plan) { _ in (canonicalData,200) }
        for bad in ["<html>not SSE</html>","data: {bad json\n\n","data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n","data: {\"type\":\"response.refusal.delta\",\"delta\":\"No\"}\n\n"] {
            do {
                _=try ModelClient.completedChatGPTText(Data(bad.utf8))
                preconditionFailure("Invalid stream accepted")
            } catch is ModelClient.Failure { }
        }

        let beforePlan=german
        do {
            _=try await ModelClient.next(plan,story:german,answer:"Sagen: «Stay here.»") { _ in
                try planSSE(["action_prose":"Mira spricht.\n\n— Stay here.","reaction_prose":"Lenz bleibt an der Tür.","options":testOptions],event:nil)
            }
            preconditionFailure("Incomplete SSE accepted")
        } catch is ModelClient.Failure { }
        do {
            _=try await ModelClient.next(plan,story:german,answer:"Sagen: «Stay here.»") { _ in
                try planSSE(["action_prose":"Mira spricht.\n\n— Stay here.","reaction_prose":"Lenz bleibt an der Tür.","options":testOptions],event:["type":"response.failed","response":["error":["code":"subscription_sharing_usage_limit_exceeded"]]])
            }
            preconditionFailure("Failed SSE accepted")
        } catch let err as ModelClient.Failure { precondition(err.localizedDescription.contains("лимит ChatGPT")) }
        do {
            try await ModelClient.check(plan) { _ in
                (Data("{\"error\":{\"code\":\"subscription_sharing_usage_limit_exceeded\"}}".utf8),429)
            }
            preconditionFailure("Limit error accepted")
        } catch let err as ModelClient.Failure { precondition(err.localizedDescription.contains("лимит ChatGPT")) }
        do {
            _=try await ModelClient.next(plan,story:german,answer:"Сказать: «Stay here.»") { _ in
                try planSSE(["action_prose":"Mira spricht.\n\n— Stay here.","reaction_prose":"Lenz bleibt an der Tür.","options":testOptions],event:["type":"response.completed"])
            }
            preconditionFailure("Incomplete completion accepted")
        } catch is ModelClient.Failure { }
        precondition(beforePlan==german)
        // Silent player moves in English/German may have speaking NPC reactions,
        // but the action part must never invent a player's spoken line.
        for silent in ["Nicht sagen","Nichts sagen","Sag nichts","Schweigen","Do not say anything",
                       "Don't say anything","Say nothing","Stay silent"] {
            var trial=german
            let quiet=try await ModelClient.next(c,story:trial,answer:silent) { _ in
                try response(["action_prose":"Mira schweigt.","reaction_prose":"Lenz blickt sie an.\n\n— Alles in Ordnung?","options":testOptions])
            }
            precondition(quiet.scene.contains("— Alles in Ordnung?"))
            trial.turns.append(quiet)
            let before=trial
            let invented:ModelClient.Transport={ _ in
                try response(["action_prose":"Mira hebt den Kopf.\n\n— Ich bin hier.","reaction_prose":"Lenz bleibt stehen.","options":testOptions])
            }
            do {
                _=try await ModelClient.next(c,story:trial,answer:silent,transport:invented)
                preconditionFailure("Invented dialogue accepted: "+silent)
            } catch is ModelClient.Failure { }
            do {
                _=try await ModelClient.regenerate(c,story:trial,transport:invented)
                preconditionFailure("Invented regenerated dialogue accepted: "+silent)
            } catch is ModelClient.Failure { }
            precondition(trial==before)
            let changed=try await ModelClient.regenerate(c,story:trial) { _ in
                try response(["action_prose":"Mira bleibt wortlos.","reaction_prose":"Lenz nickt.\n\n— Es ist spät.","options":testOptions])
            }
            precondition(changed.scene.contains("— Es ist spät."))
        }
        for move in ["Sagen: „I’ll be back at dawn.“","Do not answer the guard; say: „I’ll be back at dawn.“"] {
            let good=try await ModelClient.next(c,story:german,answer:move) { _ in
                try response(["action_prose":"Mira spricht.\n\n— I’ll be back at dawn.","reaction_prose":"Lenz nickt.","options":testOptions])
            }
            precondition(good.scene.contains("— I’ll be back at dawn."))
            do {
                _=try await ModelClient.next(c,story:german,answer:move) { _ in
                    try response(["action_prose":"Mira bleibt stehen.","reaction_prose":"Lenz nickt.","options":testOptions])
                }
                preconditionFailure("Missing affirmative dialogue accepted: "+move)
            } catch is ModelClient.Failure { }
            var trial=german
            trial.turns.append(good)
            let before=trial
            let changed=try await ModelClient.regenerate(c,story:trial) { _ in
                try response(["action_prose":"Mira flüstert.\n\n— I’ll be back at dawn.","reaction_prose":"Lenz sieht auf.","options":testOptions])
            }
            precondition(changed.scene.contains("— I’ll be back at dawn."))
            do {
                _=try await ModelClient.regenerate(c,story:trial) { _ in
                    try response(["action_prose":"Mira bleibt stehen.","reaction_prose":"Lenz nickt.","options":testOptions])
                }
                preconditionFailure("Missing affirmative regenerated dialogue accepted: "+move)
            } catch is ModelClient.Failure { }
            precondition(trial==before)
        }


        // Shared memory budget is used by preview, actual next, regeneration and explicit summary.
        let canon=MemoryNote(id:"must",title:"Secret",text:"The key is never silver.",kind:"critical",knownBy:["author"])
        let relevant=MemoryNote(id:"rel",title:"Lantern",text:"The lantern light flickers.",tags:["lantern"])
        let irrelevant=MemoryNote(id:"unrel",title:"Snow",text:"Unrelated snowpeak",tags:["mountain"])
        let disabled=MemoryNote(id:"off",text:"Disabled secret",kind:"critical",enabled:false)
        var memoryStory=Story(title:"Archive",people:[person,Person(name:"Lenz",id:"lenz")],player:0,language:"en",
                              notes:[canon,relevant,irrelevant,disabled,MemoryNote(id:"p",text:"Lenz found a letter.",kind:"plot",atTurn:1)])
        memoryStory.turns=[Turn(scene:"Opening.",options:testOptions)]
        let preview=ModelClient.contextPreview(memoryStory,answer:"Inspect lantern")
        precondition(!preview.mandatoryOverflow && preview.estimatedTokens+preview.reserve<=preview.window)
        precondition(Set(preview.includedNotes.map(\.id))==["must","rel","p"])
        let withMemory=try await ModelClient.next(c,story:memoryStory,answer:"Inspect lantern") { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            precondition(outer?["max_tokens"] as? Int==1024)
            let messages=outer?["messages"] as? [[String:String]]
            precondition(messages?.first?["content"]?.contains("knownBy") == true)
            let json=try JSONSerialization.jsonObject(with:Data((messages?.last?["content"] ?? "").utf8)) as? [String:Any]
            let context=json?["context"] as? [String:Any]
            let notes=context?["notes"] as? [[String:Any]]
            precondition(notes?.contains(where:{$0["text"] as? String==canon.text && $0["knownBy"] as? [String]==["author"]})==true)
            precondition(notes?.contains(where:{$0["text"] as? String==disabled.text})==false)
            precondition(notes?.contains(where:{$0["text"] as? String==irrelevant.text})==false)
            return try response(["action_prose":"Mira looks at the lantern.","reaction_prose":"A shadow moves.","options":testOptions])
        }
        memoryStory.turns.append(withMemory)
        let suggestion=try await ModelClient.summarize(c,story:memoryStory) { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            precondition(outer?["max_tokens"] as? Int==1024)
            return try response(["summary":"Mira investigated the lantern."])
        }
        precondition(suggestion=="Mira investigated the lantern." && memoryStory.notes.count==5)
        var checkpoints=memoryStory
        let summaryEarlier=MemoryNote(id:"plot-summary:\(checkpoints.id):1",text:"Earlier summary.",kind:"plot",atTurn:1)
        let summaryLater=MemoryNote(id:"plot-summary:\(checkpoints.id):2",text:"Newer summary.",kind:"plot",atTurn:2)
        checkpoints.notes.append(contentsOf:[summaryEarlier,summaryLater])
        let currentPreview=ModelClient.contextPreview(checkpoints,answer:"Inspect lantern")
        precondition(currentPreview.includedNotes.contains(summaryLater) && !currentPreview.includedNotes.contains(summaryEarlier))
        precondition(currentPreview.includedNotes.contains(where:{$0.id=="p"}))
        let earlierContext=try checkpoints.branch(name:"Before second summary",keepTurns:1)
        let earlierPreview=ModelClient.contextPreview(earlierContext,answer:"Inspect lantern")
        precondition(earlierPreview.includedNotes.contains(summaryEarlier) && !earlierPreview.includedNotes.contains(summaryLater))
        precondition(checkpoints.notes.contains(summaryEarlier) && checkpoints.notes.contains(summaryLater))
        var longStory=memoryStory
        longStory.setBudget(window:4096,reserve:512)
        let longText=String(repeating:"Old words. ",count:1600)
        longStory.turns.insert(Turn(scene:longText,options:testOptions),at:0)
        let limited=ModelClient.contextPreview(longStory,answer:"Inspect lantern")
        precondition(!limited.mandatoryOverflow && limited.excludedPosts>=1)
        let saved=longStory
        _=try await ModelClient.next(c,story:longStory,answer:"Inspect lantern") { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let messages=outer?["messages"] as? [[String:String]]
            let json=try JSONSerialization.jsonObject(with:Data((messages?.last?["content"] ?? "").utf8)) as? [String:Any]
            let context=json?["context"] as? [String:Any]
            let recent=context?["recent"] as? [[String:String]]
            precondition(recent?.contains(where:{$0["scene"]==withMemory.scene})==true)
            precondition(recent?.contains(where:{$0["scene"]==longText})==false)
            return try response(["action_prose":"Mira looks.","reaction_prose":"The light fades.","options":testOptions])
        }
        precondition(saved==longStory)
        longStory.notes.append(MemoryNote(text:String(repeating:"Mandatory ",count:10000),kind:"critical"))
        let overflow=ModelClient.contextPreview(longStory,answer:"Inspect lantern")
        precondition(overflow.mandatoryOverflow)
        do {
            _=try await ModelClient.next(c,story:longStory,answer:"Inspect lantern",transport:noIO)
            preconditionFailure("An overflowing mandatory context was sent")
        } catch is ModelClient.Failure { }
        longStory.contextBudgetEnabled=false
        let full=ModelClient.contextPreview(longStory,answer:"Inspect lantern")
        precondition(!full.mandatoryOverflow && full.excludedPosts==0 && full.estimatedTokens+full.reserve>full.window)
        let expectedPosts=longStory.turns.map(\.prose)
        _=try await ModelClient.next(plan,story:longStory,answer:"Inspect lantern") { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let input=outer?["input"] as? [[String:String]]
            let json=try JSONSerialization.jsonObject(with:Data((input?.first?["content"] ?? "").utf8)) as? [String:Any]
            let context=json?["context"] as? [String:Any]
            let recent=context?["recent"] as? [[String:String]]
            precondition(recent?.compactMap{$0["scene"]}==expectedPosts && outer?["max_output_tokens"]==nil)
            return try planSSE(["action_prose":"Mira looks.","reaction_prose":"The light fades.","options":testOptions])
        }
        let decoded=try JSONDecoder().decode(Story.self,from:JSONEncoder().encode(longStory))
        precondition(!decoded.contextBudgetEnabled)
        let branch=try longStory.branch(name:"Unbounded fork",keepTurns:1)
        precondition(!branch.contextBudgetEnabled)
        longStory.contextBudgetEnabled=true
        precondition(ModelClient.contextPreview(longStory,answer:"Inspect lantern").mandatoryOverflow)
        let spoken=try await ModelClient.next(demo,story:story,answer:"Спросить: «Где маяк?»",transport:noIO)
        precondition(spoken.scene.contains("\n— Где маяк?") && spoken.answer=="Спросить: «Где маяк?»")
        let proposed=try await ModelClient.next(demo,story:story,answer:"Спросить имя незнакомца",transport:noIO)
        precondition(proposed.scene.contains("\n— Как тебя зовут?"))
        let quiet=try await ModelClient.next(demo,story:story,answer:"Осмотреть табличку «Выход» и прочитать имя молча",transport:noIO)
        precondition(!quiet.scene.contains("\n— ") && !quiet.scene.contains("произносит"))
        let declined=try await ModelClient.next(demo,story:story,answer:"Не спросить имя, а молча осмотреть записку",transport:noIO)
        precondition(!declined.scene.contains("\n— "))
        var speakingNovel=story
        speakingNovel.turns=[opening,spoken]
        let alternativeSpeech=try await ModelClient.regenerate(demo,story:speakingNovel,transport:noIO)
        precondition(alternativeSpeech.scene.contains("\n— Где маяк?") && alternativeSpeech.scene != spoken.scene)
        for (name,host,path,model) in [
            ("DeepSeek","api.deepseek.com","/chat/completions","deepseek-flash"),
            ("Kimi","api.moonshot.ai","/v1/chat/completions","kimi-k3.1-pro"),
            ("Qwen Cloud","ap-southeast-1.maas.qwencloudapi.com","/compatible-mode/v1/chat/completions","qwen3.8-flash"),
            ("NVIDIA NIM","integrate.api.nvidia.com","/v1/chat/completions","moonshotai/kimi-k3.1-pro"),
            ("SiliconFlow","api.siliconflow.com","/v1/chat/completions","deepseek-ai/DeepSeek-V4.1-Flash-1017")
        ] {
            precondition(ModelClient.defaultModel(name)==model)
            try await ModelClient.check(ModelConfig(provider:name,model:model,key:"fixture-token")) { request in
                precondition(request.url?.host==host && request.url?.path==path && request.url?.scheme=="https")
                precondition(request.value(forHTTPHeaderField:"Authorization")=="Bearer fixture-token")
                precondition(request.value(forHTTPHeaderField:"Accept")=="application/json")
                let sent=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
                precondition(sent?["stream"] as? Bool==false && sent?["model"] as? String==model)
                if name=="DeepSeek" {
                    precondition((sent?["thinking"] as? [String:String])?["type"]=="disabled")
                } else { precondition(sent?["thinking"]==nil) }
                if name=="NVIDIA NIM" { precondition(sent?["reasoning_effort"] as? String=="low") }
                return try response(["ok":true])
            }
        }
        let statusHost="https://integrate.api.nvidia.com"
        var initial=URLRequest(url:URL(string:statusHost+"/v1/chat/completions")!)
        initial.httpMethod="POST"
        initial.setValue("Bearer fixture-token",forHTTPHeaderField:"Authorization")
        let queued=try await ModelClient.completeNIM(initial,via:{ request in
            let url=request.url!
            if request.httpMethod=="POST" {
                return (Data(),HTTPURLResponse(url:url,statusCode:202,httpVersion:nil,headerFields:["NVCF-REQID":"req-1234_A"])!)
            }
            precondition(request.httpMethod=="GET" && url.absoluteString==statusHost+"/v1/status/req-1234_A")
            precondition(request.value(forHTTPHeaderField:"Authorization")=="Bearer fixture-token" && request.httpBody==nil)
            return (Data("finished".utf8),HTTPURLResponse(url:url,statusCode:200,httpVersion:nil,headerFields:nil)!)
        },delayNanoseconds:0)
        precondition(queued.1==200 && String(decoding:queued.0,as:UTF8.self)=="finished")
        do {
            _=try await ModelClient.completeNIM(initial,via:{ request in
                precondition(request.httpMethod=="POST")
                return (Data(),HTTPURLResponse(url:request.url!,statusCode:202,httpVersion:nil,headerFields:["NVCF-REQID":"../escaped"])!)
            },delayNanoseconds:0)
            preconditionFailure("An untrusted status ID was accepted")
        } catch is ModelClient.Failure { }
        let result=try await ModelClient.next(c,story:story,answer:"Посмотреть вокруг") { request in
            precondition(request.url?.host=="generativelanguage.googleapis.com")
            precondition(request.url?.path=="/v1beta/openai/chat/completions")
            precondition(request.value(forHTTPHeaderField:"Authorization")=="Bearer fake-key")
            let payload=String(decoding:request.httpBody ?? Data(),as:UTF8.self)
            precondition(!payload.contains("avatar") && !payload.contains("fake-key"))
            precondition(payload.contains("прямую реплику") && payload.contains("бессловесное действие"))
            return try response(["action_prose":"Мира осмотрелась.\n\nЗадержала взгляд на маяке.","reaction_prose":"Маяк погас.","options":["А","Б","В","Г"]])
        }
        precondition(result.scene=="Мира осмотрелась.\n\nЗадержала взгляд на маяке.\n\nМаяк погас.")
        var bounded=story
        bounded.minResponseWords=50;bounded.maxResponseWords=100
        let boundedTurn=try await ModelClient.next(c,story:bounded,answer:"Посмотреть вокруг") { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let system=(outer?["messages"] as? [[String:String]])?.first?["content"] ?? ""
            precondition(system.contains("от 50 до 100 слов") && system.contains("action_prose и reaction_prose, без options"))
            // Short but otherwise valid result is accepted; no automatic retry solely for length.
            return try response(["action_prose":"Мира осмотрелась.","reaction_prose":"Маяк погас.","options":["1","2","3","4"]])
        }
        precondition(boundedTurn.scene=="Мира осмотрелась.\n\nМаяк погас.")
        bounded.turns=[opening,boundedTurn]
        let boundedAlternate=try await ModelClient.regenerate(c,story:bounded) { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let system=(outer?["messages"] as? [[String:String]])?.first?["content"] ?? ""
            precondition(system.contains("от 50 до 100 слов") && system.contains("Перегенерируй"))
            return try response(["action_prose":"Мира осмотрелась.","reaction_prose":"Маяк вспыхнул.","options":["1","2","3","4"]])
        }
        precondition(boundedAlternate.scene.contains("вспыхнул"))
        _=try await ModelClient.generateOpening(c,title:story.title,era:story.era,world:story.world,
                                                people:story.people,player:person,minResponseWords:0,maxResponseWords:100) { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let system=(outer?["messages"] as? [[String:String]])?.first?["content"] ?? ""
            precondition(system.contains("художественного вступления scene") && system.contains("не более 100 слов"))
            return try response(["scene":"Маяк погас."])
        }

        do {
            _=try await ModelClient.next(c,story:story,answer:"Осмотреться") { _ in
                try response(["action_prose":"Только действие.","options":["А","Б","В","Г"]])
            }
            preconditionFailure("Missing reaction accepted")
        } catch is ModelClient.Failure { }
        let exact=try await ModelClient.next(c,story:story,answer:"Сказать: „Я вернусь к рассвету“") { _ in
            try response(["action_prose":"Мира замерла.\n\n— Я вернусь к рассвету.",
                          "reaction_prose":"Сторож поднял голову.\n\n— Буду ждать.","options":["1","2","3","4"]])
        }
        precondition(exact.scene.contains("— Буду ждать."))
        for (answer,action) in [("Спросить, кто рядом","Мира спросила, кто рядом."),
                                ("Промолчать","— Я всё знаю.") ] {
            do {
                _=try await ModelClient.next(c,story:story,answer:answer) { _ in
                    try response(["action_prose":action,"reaction_prose":"Сторож ушёл.","options":["1","2","3","4"]])
                }
                preconditionFailure("Accepted prose inconsistent with the player's speech")
            } catch is ModelClient.Failure { }
        }
        var novel=story
        novel.turns=[opening]
        let firstRegen=try await ModelClient.regenerate(demo,story:novel,transport:noIO)
        precondition(firstRegen.scene==opening.scene && Set(firstRegen.options) != Set(opening.options))
        try novel.addRevision(firstRegen)
        let nextRegen=try await ModelClient.regenerate(demo,story:novel,transport:noIO)
        precondition(nextRegen.scene==opening.scene && nextRegen.options != firstRegen.options)
        novel.clearRevisions()
        novel.turns.append(result)
        let demoRegen=try await ModelClient.regenerate(demo,story:novel,transport:noIO)
        precondition(demoRegen.answer==result.answer && demoRegen.scene != result.scene)
        try novel.addRevision(demoRegen)
        let originalAnswer=result.answer
        let liveRegen=try await ModelClient.regenerate(c,story:novel) { request in
            let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
            let messages=outer?["messages"] as? [[String:String]]
            let input=Data((messages?.last?["content"] ?? "").utf8)
            let json=try JSONSerialization.jsonObject(with:input) as? [String:Any]
            precondition(json?["action"] as? String==originalAnswer)
            let context=json?["context"] as? [String:Any]
            precondition((context?["recent"] as? [[String:String]])?.count==1)
            precondition((json?["previous_versions"] as? [[String:Any]])?.count==2)
            return try response(["action_prose":"Мира осмотрелась.","reaction_prose":"В гавани загорелись огни.","options":["1","2","3","4"]])
        }
        precondition(liveRegen.answer==originalAnswer && liveRegen.prose.contains("загорелись"))
        let analyzed=try await ModelClient.analyze(c,person:Person(notes:"Бережёт письма.")) { _ in
            try response(["name":"Мира","age":"17","traits":"Бережлива."])
        }
        precondition(analyzed.name=="Мира" && analyzed.age.isEmpty && analyzed.traits=="Бережлива.")
        let guess=try await ModelClient.analyze(demo,person:Person(notes:"Её зовут Лада, ей 27 лет. По профессии картограф. Она боится открытой воды."),transport:noIO)
        precondition(guess.name=="Лада" && guess.age=="27" && guess.job=="картограф" && guess.traits.contains("боится"))
        let tags=["флафф","ангст","медленный роман"]
        var tagged=story
        tagged.tones=tags
        let taggedOpening=try await ModelClient.opening(c,story:tagged,first:first) { request in
            try assertTone(request,tags:tags)
            return try response(["options":["А","Б","В","Г"]])
        }
        tagged.turns=[taggedOpening]
        let taggedTurn=try await ModelClient.next(c,story:tagged,answer:"Спросить: «Где маяк?»") { request in
            try assertTone(request,tags:tags)
            return try response(["action_prose":"— Где маяк?","reaction_prose":"Сторож указал дорогу.","options":["1","2","3","4"]])
        }
        tagged.turns.append(taggedTurn)
        _=try await ModelClient.regenerate(c,story:tagged) { request in
            try assertTone(request,tags:tags)
            return try response(["action_prose":"— Где маяк?","reaction_prose":"Сторож задумался и показал карту.","options":["1","2","3","4"]])
        }
        for source in ["","В гавани вспыхнул огонь."] {
            let rewritten=try await ModelClient.generateOpening(c,title:tagged.title,era:tagged.era,world:tagged.world,people:tagged.people,player:person,source:source,tones:tags) { request in
                try assertTone(request,tags:tags,opening:true)
                return try response(["scene":"В гавани вспыхнул огонь."])
            }
            precondition(!rewritten.isEmpty)
        }
        var warm=story;warm.tones=["флафф"]
        var tragic=story;tragic.tones=["ангст"]
        let warmTurn=try await ModelClient.next(demo,story:warm,answer:"Осмотреться",transport:noIO)
        let tragicTurn=try await ModelClient.next(demo,story:tragic,answer:"Осмотреться",transport:noIO)
        precondition(warmTurn.scene != tragicTurn.scene && warmTurn.options != tragicTurn.options)
        print("iOS replay model fixtures passed: Demo offline, known Gemini route, two parts in order, and age validation.")
    }
    static func planSSE(_ payload:[String:Any],event:[String:Any]?=["type":"response.completed","response":["status":"completed"]])throws->(Data,Int) {
        let reply=String(decoding:try JSONSerialization.data(withJSONObject:payload),as:UTF8.self)
        let middle=reply.index(reply.startIndex,offsetBy:reply.count/2)
        var events:[[String:Any]]=[["type":"response.created"],["type":"response.output_text.delta","delta":String(reply[..<middle])],["type":"response.output_text.delta","delta":String(reply[middle...])]]
        if let event { events.append(event) }
        let bytes=try events.map{ "data: "+String(decoding:try JSONSerialization.data(withJSONObject:$0),as:UTF8.self)+"\r\n\r\n" }.joined()
        return (Data(bytes.utf8),200)
    }
    static func assertTone(_ request:URLRequest,tags:[String],opening:Bool=false) throws {
        let outer=try JSONSerialization.jsonObject(with:request.httpBody ?? Data()) as? [String:Any]
        let messages=outer?["messages"] as? [[String:String]]
        let instruction=messages?.first?["content"] ?? ""
        precondition(instruction.contains("Не придумывай факты о прошлом") && instruction.contains("Неизвестное оставляй неизвестным") && instruction.contains("Отклонённые версии и невыбранные варианты не канон") && instruction.contains("не переписывая прошлое"))
        precondition(instruction.contains("флафф/fluff") && instruction.contains("болезненные темы ни для одного персонажа") && instruction.contains("Ангст/angst") && instruction.contains("произвольные метки"))
        let input=Data((messages?.last?["content"] ?? "").utf8)
        let payload=try JSONSerialization.jsonObject(with:input) as? [String:Any]
        let context=opening ? payload : payload?["context"] as? [String:Any]
        precondition(context?["tones"] as? [String]==tags)
    }
    static func response(_ payload:[String:Any])throws->(Data,Int) {
        let raw=String(decoding:try JSONSerialization.data(withJSONObject:payload),as:UTF8.self)
        return (try JSONSerialization.data(withJSONObject:["choices":[["message":["content":raw]]]]),200)
    }
}
