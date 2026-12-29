import Foundation
import UIKit
import CryptoKit
import Security
import Network

// Preview support for genuinely local Replay installs. No client secret,
// borrowed registration or ChatGPT private endpoint is used.
struct ChatGPTModel: Identifiable, Hashable, Sendable {
    let slug:String
    let displayName:String
    var id:String { slug }
}
struct ChatGPTProfile: Identifiable, Hashable {
    let id:String
    let label:String
    let connected:Bool
}
private struct ChatGPTCredentials: Codable, Sendable {
    var access:String
    var refresh:String
    var idToken:String
    var expires:Date
    var earliestRefresh:Date?
    var scopes:[String]
    var plan:Bool { scopes.contains("resource.invoke") && scopes.contains("chatgpt.tokens.use.direct") }
}
private struct ChatGPTRegistration: Codable {
    var id:String
    var subject:String?
    var email:String?
    var credentials:ChatGPTCredentials?
    var selectedModel:String?
    var planWasDenied:Bool?
}
private struct ChatGPTVault: Codable {
    var hostID="urn:uuid:"+UUID().uuidString.lowercased()
    var registrations:[ChatGPTRegistration]=[]
    var active:String?
    var welcomeShown=false
}
private struct ChatGPTProtocolError: LocalizedError {
    var message:String
    var code:String? = nil
    var errorDescription:String? { message }
}
private enum ChatGPTOAuth {
    static let issuer="https://auth.openai.com"
    static let resource="https://api.openai.com/v1"
    static let auth=URL(string:issuer+"/api/accounts/authorize")!
    static let token=URL(string:issuer+"/api/accounts/oauth/token")!
    static let discovery=URL(string:issuer+"/.well-known/openid-configuration")!
    static let scope="openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    static let connectError="Не удалось безопасно подключиться к ChatGPT."
    static let invalid="Не удалось подтвердить авторизацию ChatGPT. Войди снова."
    static let expired="Подключение ChatGPT истекло. Войди снова."
    static let noPlan="Разрешение на использование плана ChatGPT не предоставлено."
    static func random() throws -> String {
        var bytes=[UInt8](repeating:0,count:32)
        guard SecRandomCopyBytes(kSecRandomDefault,bytes.count,&bytes)==errSecSuccess else {
            throw ChatGPTProtocolError(message:invalid)
        }
        return base64URL(Data(bytes))
    }
    static func base64URL(_ bytes:Data)->String {
        bytes.base64EncodedString().replacingOccurrences(of:"+",with:"-").replacingOccurrences(of:"/",with:"_").replacingOccurrences(of:"=",with:"")
    }
    static func decodeURL(_ input:String)->Data? {
        guard input.utf8.count<=262144,input.utf8.allSatisfy({
            (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) || $0==45 || $0==95
        }) else { return nil }
        var result=input.replacingOccurrences(of:"-",with:"+").replacingOccurrences(of:"_",with:"/")
        result+=String(repeating:"=",count:(4-result.count%4)%4)
        return Data(base64Encoded:result)
    }
    static func challenge(_ verifier:String)->String {
        base64URL(Data(SHA256.hash(data:Data(verifier.utf8))))
    }
    static func form(_ fields:[String:String])->Data {
        let allowed=CharacterSet.alphanumerics.intersection(CharacterSet(charactersIn:"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")).union(CharacterSet(charactersIn:"-._~"))
        func escape(_ value:String)->String { value.addingPercentEncoding(withAllowedCharacters:allowed) ?? "" }
        return Data(fields.sorted{$0.key<$1.key}.map{escape($0.key)+"="+escape($0.value)}.joined(separator:"&").utf8)
    }
    private final class NoRedirect:NSObject,URLSessionTaskDelegate,@unchecked Sendable {
        func urlSession(_ session:URLSession,task:URLSessionTask,willPerformHTTPRedirection response:HTTPURLResponse,
                        newRequest request:URLRequest,completionHandler:@escaping @Sendable (URLRequest?)->Void) { completionHandler(nil) }
    }
    private static let session:URLSession={
        let config=URLSessionConfiguration.ephemeral
        config.urlCache=nil;config.httpCookieStorage=nil;config.urlCredentialStorage=nil
        config.httpShouldSetCookies=false;config.timeoutIntervalForResource=35
        return URLSession(configuration:config,delegate:NoRedirect(),delegateQueue:nil)
    }()
    static func endpoint(_ value:Any?)throws->URL {
        guard let raw=value as? String,let url=URL(string:raw),
              url.scheme=="https",url.host=="auth.openai.com",url.port==nil,url.user==nil,url.password==nil,url.fragment==nil else {
            throw ChatGPTProtocolError(message:invalid)
        }
        return url
    }
    static func send(_ url:URL,fields:[String:String]?=nil,bearer:String?=nil)async throws->Data {
        var request=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:25)
        request.setValue("application/json",forHTTPHeaderField:"Accept")
        if let fields {
            request.httpMethod="POST"
            request.setValue("application/x-www-form-urlencoded",forHTTPHeaderField:"Content-Type")
            request.httpBody=form(fields)
        }
        if let bearer {
            guard !bearer.isEmpty,!bearer.contains(where:{$0.isNewline}) else { throw ChatGPTProtocolError(message:invalid) }
            request.setValue("Bearer "+bearer,forHTTPHeaderField:"Authorization")
        }
        let bytes:Data,response:URLResponse
        do {
            let (stream,http)=try await session.bytes(for:request);response=http
            var body=Data()
            for try await byte in stream {
                guard body.count<1_048_576 else { throw ChatGPTProtocolError(message:connectError) }
                body.append(byte)
            }
            bytes=body
        } catch is CancellationError { throw CancellationError() }
        catch let err as ChatGPTProtocolError { throw err }
        catch { throw ChatGPTProtocolError(message:connectError) }
        guard let http=response as? HTTPURLResponse else { throw ChatGPTProtocolError(message:connectError) }
        guard http.statusCode==200 else {
            let outer=try? JSONSerialization.jsonObject(with:bytes) as? [String:Any]
            let code=outer?["error"] as? String ?? (outer?["error"] as? [String:Any])?["code"] as? String
            if ["invalid_grant","invalid_refresh_token","token_expired","refresh_token_expired","refresh_token_invalidated","refresh_token_reused"].contains(code ?? "") {
                throw ChatGPTProtocolError(message:expired,code:code)
            }
            if http.statusCode==401 || http.statusCode==403 { throw ChatGPTProtocolError(message:invalid,code:code) }
            if http.statusCode==429 { throw ChatGPTProtocolError(message:"Достигнут лимит ChatGPT. Проверь использование в настройках ChatGPT.",code:code) }
            throw ChatGPTProtocolError(message:connectError,code:code)
        }
        return bytes
    }
    static func json(_ data:Data)throws->[String:Any] {
        guard let obj=try? JSONSerialization.jsonObject(with:data) as? [String:Any] else { throw ChatGPTProtocolError(message:invalid) }
        return obj
    }
    static func metadata()async throws->[String:Any] {
        let data=try await send(discovery)
        let meta=try json(data)
        guard meta["issuer"] as? String==issuer else { throw ChatGPTProtocolError(message:invalid) }
        return meta
    }
    static func validClient(_ client:String)->Bool {
        client != "dynamic_agent_client" && !client.isEmpty && client.utf8.count<=256 &&
        client.utf8.allSatisfy{ (48...57).contains($0)||(65...90).contains($0)||(97...122).contains($0)||$0==45||$0==95||$0==46 }
    }
    static func tokenFields(_ obj:[String:Any],old:ChatGPTCredentials?=nil)throws->ChatGPTCredentials {
        let returned=(obj["scope"] as? String).map{ $0.split(whereSeparator:{$0.isWhitespace}).map(String.init) }
        // On first authorization absent scope means plan use is NOT granted;
        // refresh may omit unchanged scope, as permitted by OAuth.
        let scopes=returned ?? old?.scopes ?? []
        let plan=scopes.contains("resource.invoke") && scopes.contains("chatgpt.tokens.use.direct")
        let identity=obj["id_token"] as? String ?? old?.idToken ?? ""
        if !plan {
            // Validated identity-only connections are useful even when there
            // are no API tokens in the response. Never use them for inference.
            return ChatGPTCredentials(access:"",refresh:obj["refresh_token"] as? String ?? "",idToken:identity,expires:Date(),earliestRefresh:nil,scopes:scopes)
        }
        guard let access=obj["access_token"] as? String,!access.isEmpty,!access.contains(where:{$0.isNewline}),
              let kind=obj["token_type"] as? String,kind.lowercased()=="bearer",
              let expiry=obj["expires_in"] as? NSNumber,expiry.doubleValue>0,expiry.doubleValue<=86_400 else {
            throw ChatGPTProtocolError(message:invalid)
        }
        let refresh=obj["refresh_token"] as? String ?? ""
        if scopes.contains("offline_access"),refresh.isEmpty { throw ChatGPTProtocolError(message:invalid) }
        let earliest:Date?
        if let n=obj["earliest_refresh_at"] as? NSNumber { earliest=Date(timeIntervalSince1970:n.doubleValue) }
        else if let raw=obj["earliest_refresh_at"] as? String {
            if let seconds=Double(raw),seconds.isFinite { earliest=Date(timeIntervalSince1970:seconds) }
            else {
                let formatter=ISO8601DateFormatter()
                formatter.formatOptions=[.withInternetDateTime,.withFractionalSeconds]
                let fractional=formatter.date(from:raw)
                formatter.formatOptions=[.withInternetDateTime]
                earliest=fractional ?? formatter.date(from:raw)
            }
        } else { earliest=nil }
        return ChatGPTCredentials(access:access,refresh:refresh,idToken:identity,expires:Date().addingTimeInterval(expiry.doubleValue),earliestRefresh:earliest,scopes:scopes)
    }
    static func identity(_ token:String,client:String,nonce:String?,expectedSubject:String?)async throws->(subject:String,email:String?) {
        let chunks=token.split(separator:".",omittingEmptySubsequences:false).map(String.init)
        guard chunks.count==3,let headerData=decodeURL(chunks[0]),let payloadData=decodeURL(chunks[1]),
              let signature=decodeURL(chunks[2]) else { throw ChatGPTProtocolError(message:invalid) }
        let header=try json(headerData),claims=try json(payloadData)
        guard header["alg"] as? String=="RS256",let kid=header["kid"] as? String,!kid.isEmpty,
              claims["iss"] as? String==issuer,
              let expiry=claims["exp"] as? NSNumber,expiry.doubleValue>Date().timeIntervalSince1970,
              let sub=claims["sub"] as? String,!sub.isEmpty,
              expectedSubject==nil || sub==expectedSubject,
              nonce==nil || claims["nonce"] as? String==nonce else { throw ChatGPTProtocolError(message:invalid) }
        let audience=(claims["aud"] as? [String]) ?? (claims["aud"] as? String).map{[$0]} ?? []
        guard audience.contains(client),audience.count==1 || claims["azp"] as? String==client else { throw ChatGPTProtocolError(message:invalid) }
        if let azp=claims["azp"] as? String,azp != client { throw ChatGPTProtocolError(message:invalid) }
        if let nbf=claims["nbf"] as? NSNumber,nbf.doubleValue>Date().timeIntervalSince1970+60 { throw ChatGPTProtocolError(message:invalid) }
        let meta=try await metadata()
        let jwks=try await json(send(endpoint(meta["jwks_uri"])))
        let keys=(jwks["keys"] as? [[String:Any]] ?? []).filter{
            $0["kid"] as? String==kid && $0["kty"] as? String=="RSA" &&
            ($0["alg"]==nil || $0["alg"] as? String=="RS256") && ($0["use"]==nil || $0["use"] as? String=="sig")
        }
        guard keys.count==1,let n=keys[0]["n"] as? String,let e=keys[0]["e"] as? String,
              let modulus=decodeURL(n),modulus.count>=256,modulus.count<=1024,
              let exponent=decodeURL(e),!exponent.isEmpty,exponent.count<=8 else { throw ChatGPTProtocolError(message:invalid) }
        // Security.framework imports an RSA public key in PKCS#1 DER form.
        func der(_ tag:UInt8,_ input:Data)->Data {
            var out=Data([tag])
            if input.count<128 { out.append(UInt8(input.count)) }
            else {
                var count=input.count,octets=[UInt8]()
                while count>0 { octets.insert(UInt8(count&255),at:0);count>>=8 }
                out.append(UInt8(128+octets.count));out.append(contentsOf:octets)
            }
            out.append(input);return out
        }
        func integer(_ data:Data)->Data {
            var num=Data(data.drop(while:{$0==0}))
            if num.isEmpty || num.first!>=128 { num.insert(0,at:0) }
            return der(2,num)
        }
        let keyData=der(48,integer(modulus)+integer(exponent))
        let attributes:[String:Any]=[kSecAttrKeyType as String:kSecAttrKeyTypeRSA,kSecAttrKeyClass as String:kSecAttrKeyClassPublic]
        guard let key=SecKeyCreateWithData(keyData as CFData,attributes as CFDictionary,nil),
              SecKeyVerifySignature(key,.rsaSignatureMessagePKCS1v15SHA256,Data((chunks[0]+"."+chunks[1]).utf8) as CFData,signature as CFData,nil)
        else { throw ChatGPTProtocolError(message:invalid) }
        return (sub,claims["email"] as? String)
    }
}

// One bounded loopback listener per authorization. No unsolicited endpoint,
// no other interfaces, and never echo the request URL or code back to the browser.
@MainActor private final class ReplayLoopback {
    struct Result { let code:String; let client:String? }
    private let expectedState:String
    private var listener:NWListener?
    private var ready:CheckedContinuation<URL,Error>?
    private var callback:CheckedContinuation<Result,Error>?
    private var outcome:Swift.Result<Result,Error>?
    private var timer:Task<Void,Never>?
    private var connections:[ObjectIdentifier:NWConnection]=[:]
    private var uri:URL?
    init(state:String) { expectedState=state }
    func start()async throws->URL {
        let params=NWParameters.tcp
        params.requiredInterfaceType = .loopback
        params.requiredLocalEndpoint = .hostPort(host:"127.0.0.1",port:.any)
        let listener=try NWListener(using:params)
        self.listener=listener
        listener.stateUpdateHandler={ [weak self] value in
            Task { @MainActor in
                guard let self else { return }
                switch value {
                case .ready:
                    if let port=self.listener?.port,let url=URL(string:"http://127.0.0.1:\(port.rawValue)/auth/callback") {
                        self.uri=url; self.ready?.resume(returning:url);self.ready=nil
                    } else { self.stop() }
                case .failed: self.stop()
                default:break
                }
            }
        }
        listener.newConnectionHandler={ [weak self] connection in
            Task { @MainActor in
                if let self { self.accept(connection) } else { connection.cancel() }
            }
        }
        timer=Task { [weak self] in
            do { try await Task.sleep(nanoseconds:600_000_000_000) } catch { return }
            self?.stop()
        }
        return try await withCheckedThrowingContinuation { continuation in
            ready=continuation
            listener.start(queue:DispatchQueue(label:"Replay.ChatGPT.loopback"))
        }
    }
    func wait()async throws->Result {
        if let outcome { return try outcome.get() }
        return try await withCheckedThrowingContinuation { callback=$0 }
    }
    func stop(_ error:Error=ChatGPTProtocolError(message:"Вход ChatGPT отменён или время ожидания истекло.")) {
        ready?.resume(throwing:error);ready=nil
        if outcome==nil { outcome = .failure(error);callback?.resume(throwing:error);callback=nil }
        timer?.cancel();timer=nil
        listener?.cancel();listener=nil
        connections.values.forEach{$0.cancel()};connections.removeAll()
    }
    private func accept(_ connection:NWConnection) {
        guard outcome==nil,connections.count<8 else { connection.cancel();return }
        connections[ObjectIdentifier(connection)]=connection
        connection.start(queue:DispatchQueue(label:"Replay.ChatGPT.callback"))
        read(connection,bytes:Data())
    }
    private func read(_ connection:NWConnection,bytes:Data) {
        connection.receive(minimumIncompleteLength:1,maximumLength:4096) { [weak self] data,_,finished,error in
            Task { @MainActor in
                guard let self,self.outcome==nil else { connection.cancel();return }
                let next=bytes+(data ?? Data())
                if next.count>16384 || error != nil { self.close(connection,status:"400 Bad Request");return }
                if let end=next.range(of:Data("\r\n\r\n".utf8)) {
                    self.handle(connection,header:Data(next[..<end.lowerBound]))
                } else if finished { self.close(connection,status:"400 Bad Request") }
                else { self.read(connection,bytes:next) }
            }
        }
    }
    private func handle(_ c:NWConnection,header:Data) {
        guard let text=String(data:header,encoding:.utf8),let uri,let port=uri.port else { close(c,status:"400 Bad Request");return }
        let lines=text.components(separatedBy:"\r\n")
        let first=lines.first?.split(separator:" ",omittingEmptySubsequences:false) ?? []
        let hosts=lines.dropFirst().filter{$0.lowercased().hasPrefix("host:")}
        guard first.count==3,first[0]=="GET",first[1].hasPrefix("/auth/callback?"),
              hosts.count==1,hosts[0].dropFirst(5).trimmingCharacters(in:.whitespaces)=="127.0.0.1:\(port)",
              let parts=URLComponents(string:"http://127.0.0.1:\(port)"+String(first[1])),
              parts.path=="/auth/callback" else { close(c,status:"404 Not Found");return }
        let pairs=parts.queryItems ?? []
        func value(_ key:String)->String? {
            let matching=pairs.filter{$0.name==key}
            return matching.count==1 ? matching[0].value : nil
        }
        guard value("state")==expectedState else { close(c,status:"400 Bad Request");return }
        guard pairs.filter({$0.name=="error"}).count<=1,pairs.filter({$0.name=="code"}).count<=1 else { close(c,status:"400 Bad Request");return }
        if let _=value("error") {
            close(c,status:"200 OK")
            stop(ChatGPTProtocolError(message:"Авторизация ChatGPT не разрешена."));return
        }
        guard let code=value("code"),!code.isEmpty,code.utf8.count<8192,
              pairs.filter({$0.name=="client_id"}).count<=1 else { close(c,status:"400 Bad Request");return }
        let result=Result(code:code,client:value("client_id"))
        outcome = .success(result)
        callback?.resume(returning:result);callback=nil
        close(c,status:"200 OK")
        // Stop accepting new callbacks, but let the browser get its response.
        listener?.cancel();listener=nil;timer?.cancel();timer=nil
        connections.values.forEach{$0.cancel()};connections.removeAll()
    }
    private func close(_ c:NWConnection,status:String) {
        connections.removeValue(forKey:ObjectIdentifier(c))
        let body=status=="200 OK" ? "Return to Replay to finish. You can close this tab." : "Request not accepted."
        let reply="HTTP/1.1 "+status+"\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Length: \(body.utf8.count)\r\n\r\n"+body
        c.send(content:Data(reply.utf8),completion:.contentProcessed{ _ in c.cancel() })
    }
}

@MainActor private final class ChatGPTBackgroundLease {
    var id=UIBackgroundTaskIdentifier.invalid
    func begin(_ expired:@escaping @MainActor ()->Void) {
        id=UIApplication.shared.beginBackgroundTask(withName:"Replay ChatGPT sign-in"){ [weak self] in
            Task { @MainActor in expired();self?.end() }
        }
    }
    func end() { if id != .invalid { let old=id;id = .invalid;UIApplication.shared.endBackgroundTask(old) } }
}

@MainActor final class ReplayChatGPT {
    private static let vaultKey="Replay.ChatGPT.oauth.v1"
    private var state:ChatGPTVault
    private var storageValid:Bool
    private var loop:ReplayLoopback?
    private var signing=false,signingOut=false,signInCancelled=false
    private var refreshes:[String:Task<ChatGPTCredentials,Error>]=[:]
    init() {
        do {
            let bytes=try KeyVault.read(Self.vaultKey)
            state=bytes.isEmpty ? ChatGPTVault() : try JSONDecoder().decode(ChatGPTVault.self,from:Data(bytes.utf8))
            storageValid=true
        } catch { state=ChatGPTVault();storageValid=false }
    }
    var profiles:[ChatGPTProfile] {
        state.registrations.enumerated().map { index,item in
            ChatGPTProfile(id:item.id,label:(item.email ?? "ChatGPT")+" · "+String(index+1),
                connected:item.credentials != nil)
        }
    }
    var active:String? { state.active }
    private var registration:ChatGPTRegistration? { state.registrations.first{$0.id==state.active} }
    var account:String? { registration?.credentials==nil ? nil : profiles.first{$0.id==state.active}?.label }
    var planEnabled:Bool { registration?.credentials?.plan==true }
    private func persist(_ next:ChatGPTVault)throws {
        guard storageValid else { throw ReplayDataError.keychainFailure }
        let bytes=try JSONEncoder().encode(next)
        try KeyVault.write(String(decoding:bytes,as:UTF8.self),for:Self.vaultKey);state=next
    }
    func select(_ id:String)throws {
        guard !signing,!signingOut,refreshes.isEmpty,state.registrations.contains(where:{$0.id==id}) else {
            throw ChatGPTProtocolError(message:"Дождись завершения подключения ChatGPT.")
        }
        var next=state;next.active=id;try persist(next)
    }
    func cancel() { signInCancelled=true;loop?.stop() }
    var selectedModel:String? { registration?.selectedModel }
    func saveModel(_ slug:String?)throws {
        guard !signing,!signingOut,let index=state.registrations.firstIndex(where:{$0.id==state.active}),planEnabled else { throw ChatGPTProtocolError(message:ChatGPTOAuth.noPlan) }
        var next=state;next.registrations[index].selectedModel=slug;try persist(next)
    }
    func signIn(newProfile:Bool)async throws->Bool {
        guard storageValid else { throw ReplayDataError.keychainFailure }
        guard !signing,!signingOut,refreshes.isEmpty else { throw ChatGPTProtocolError(message:"Дождись завершения подключения ChatGPT.") }
        signing=true;signInCancelled=false;defer{ signing=false;loop?.stop();loop=nil }
        // Persist an opaque installation ID before opening the browser.
        try persist(state)
        let existing=newProfile ? nil : registration
        let sentClient=existing?.id ?? "dynamic_agent_client"
        let stateValue=try ChatGPTOAuth.random(),nonce=try ChatGPTOAuth.random(),verifier=try ChatGPTOAuth.random()
        let listener=ReplayLoopback(state:stateValue);loop=listener
        let redirect=try await listener.start()
        var parts=URLComponents(url:ChatGPTOAuth.auth,resolvingAgainstBaseURL:false)!
        var fields=[
            "client_id":sentClient,"ext_agent_host_id":state.hostID,
            "response_type":"code","redirect_uri":redirect.absoluteString,"resource":ChatGPTOAuth.resource,
            "scope":ChatGPTOAuth.scope,"state":stateValue,"nonce":nonce,"code_challenge_method":"S256",
            "code_challenge":ChatGPTOAuth.challenge(verifier)
        ]
        if existing==nil { fields["agent_name_hint"]="Replay" }
        else {
            fields["login_hint"]=existing?.email
            if let hint=existing?.credentials?.idToken,!hint.isEmpty { fields["id_token_hint"]=hint }
            if existing?.credentials?.plan==false || existing?.planWasDenied==true { fields["prompt"]="consent" }
        }
        parts.percentEncodedQuery=String(decoding:ChatGPTOAuth.form(fields),as:UTF8.self)
        guard let url=parts.url else { throw ChatGPTProtocolError(message:ChatGPTOAuth.invalid) }
        // UIKit may suspend the app during browser sign-in. A finite background
        // assertion makes short browser round trips possible; on expiration fail
        // closed and require a new attempt (no persistent secrets in the browser).
        let assertion=ChatGPTBackgroundLease()
        assertion.begin { [weak self] in self?.cancel() }
        defer { assertion.end() }
        guard await UIApplication.shared.open(url) else { throw ChatGPTProtocolError(message:ChatGPTOAuth.connectError) }
        let result=try await withTaskCancellationHandler(operation:{ try await listener.wait() },onCancel:{ Task { @MainActor in listener.stop() } })
        try Task.checkCancellation()
        guard !signInCancelled else { throw CancellationError() }
        let client:String
        if let existing {
            guard result.client==nil || result.client==existing.id else { throw ChatGPTProtocolError(message:ChatGPTOAuth.invalid) }
            client=existing.id
        } else {
            guard let issued=result.client,ChatGPTOAuth.validClient(issued),
                  !state.registrations.contains(where:{$0.id==issued}) else { throw ChatGPTProtocolError(message:ChatGPTOAuth.invalid) }
            client=issued
            // Retain issued registration even when the code exchange expires.
            var next=state;next.registrations.append(ChatGPTRegistration(id:issued));try persist(next)
        }
        let obj=try await ChatGPTOAuth.json(ChatGPTOAuth.send(ChatGPTOAuth.token,fields:[
            "grant_type":"authorization_code","client_id":client,"code":result.code,
            "redirect_uri":redirect.absoluteString,"code_verifier":verifier,"resource":ChatGPTOAuth.resource
        ]))
        let credentials=try ChatGPTOAuth.tokenFields(obj)
        let identity=try await ChatGPTOAuth.identity(credentials.idToken,client:client,nonce:nonce,expectedSubject:existing?.subject)
        try Task.checkCancellation()
        guard !signInCancelled else { throw CancellationError() }
        guard let index=state.registrations.firstIndex(where:{$0.id==client}) else { throw ChatGPTProtocolError(message:ChatGPTOAuth.invalid) }
        var next=state
        next.registrations[index]=ChatGPTRegistration(id:client,subject:identity.subject,email:identity.email,credentials:credentials,selectedModel:existing?.selectedModel,planWasDenied:!credentials.plan)
        next.active=client
        let welcome=credentials.plan && !next.welcomeShown
        if welcome { next.welcomeShown=true }
        try persist(next)
        return welcome
    }
    func accessToken()async throws->String {
        guard !signing,!signingOut,let current=registration,let old=current.credentials else { throw ChatGPTProtocolError(message:ChatGPTOAuth.expired) }
        guard old.plan else { throw ChatGPTProtocolError(message:ChatGPTOAuth.noPlan) }
        if old.expires.timeIntervalSinceNow>90 { return old.access }
        if let earliest=old.earliestRefresh,earliest>Date() {
            if old.expires>Date() { return old.access }
            throw ChatGPTProtocolError(message:"Использование ChatGPT временно недоступно. Повтори вручную позже.")
        }
        guard !old.refresh.isEmpty else { throw ChatGPTProtocolError(message:ChatGPTOAuth.expired) }
        let id=current.id
        let task:Task<ChatGPTCredentials,Error>
        if let pending=refreshes[id] { task=pending }
        else {
            task=Task {
                let obj=try await ChatGPTOAuth.json(ChatGPTOAuth.send(ChatGPTOAuth.token,fields:[
                    "grant_type":"refresh_token","client_id":id,"refresh_token":old.refresh,"resource":ChatGPTOAuth.resource
                ]))
                let fresh=try ChatGPTOAuth.tokenFields(obj,old:old)
                if obj["id_token"] != nil {
                    _=try await ChatGPTOAuth.identity(fresh.idToken,client:id,nonce:nil,expectedSubject:current.subject)
                }
                return fresh
            }
            refreshes[id]=task
        }
        do {
            let fresh=try await task.value
            if refreshes[id] != nil {
                var next=state
                guard let index=next.registrations.firstIndex(where:{$0.id==id}) else { throw ChatGPTProtocolError(message:ChatGPTOAuth.invalid) }
                next.registrations[index].credentials=fresh
                defer { refreshes[id]=nil }
                do { try persist(next) }
                catch {
                    // The old renewable token may already be invalid after rotation.
                    // Fail closed rather than retrying it or using stale credentials.
                    next.registrations[index].credentials=nil;state=next;storageValid=false
                    throw error
                }
            }
            guard state.active==id,state.registrations.first(where:{$0.id==id})?.credentials?.access==fresh.access else { throw ChatGPTProtocolError(message:ChatGPTOAuth.expired) }
            guard fresh.plan else { throw ChatGPTProtocolError(message:ChatGPTOAuth.noPlan) }
            try Task.checkCancellation()
            return fresh.access
        } catch {
            refreshes[id]=nil
            if let failure=error as? ChatGPTProtocolError,
               ["invalid_grant","invalid_refresh_token","token_expired","refresh_token_expired","refresh_token_invalidated","refresh_token_reused"].contains(failure.code ?? ""),
               let index=state.registrations.firstIndex(where:{$0.id==id && $0.credentials?.refresh==old.refresh}) {
                var next=state;next.registrations[index].credentials=nil;try persist(next)
            }
            throw error
        }
    }
    func models()async throws->[ChatGPTModel] {
        let id=active,token=try await accessToken()
        let obj=try await ChatGPTOAuth.json(ChatGPTOAuth.send(URL(string:ChatGPTOAuth.resource+"/models")!,bearer:token))
        guard id==active,planEnabled else { throw ChatGPTProtocolError(message:ChatGPTOAuth.expired) }
        guard let rows=obj["models"] as? [[String:Any]] else { throw ChatGPTProtocolError(message:ChatGPTOAuth.invalid) }
        var seen=Set<String>()
        return rows.compactMap { row in
            guard row["visibility"] as? String=="list",let slug=row["slug"] as? String,!slug.isEmpty,
                  let name=row["display_name"] as? String,!name.isEmpty,seen.insert(slug).inserted else { return nil }
            return ChatGPTModel(slug:slug,displayName:name)
        }
    }
    func signOut()async throws {
        guard !signing,!signingOut,refreshes.isEmpty else { throw ChatGPTProtocolError(message:"Дождись завершения подключения ChatGPT.") }
        guard let current=registration,let index=state.registrations.firstIndex(where:{$0.id==current.id}) else { return }
        signingOut=true;defer { signingOut=false }
        var revoked=current.credentials?.refresh.isEmpty != false
        if let refresh=current.credentials?.refresh,!refresh.isEmpty {
            for attempt in 0..<2 {
                do {
                    let meta=try await ChatGPTOAuth.metadata()
                    _=try await ChatGPTOAuth.send(ChatGPTOAuth.endpoint(meta["revocation_endpoint"]),fields:[
                        "token":refresh,"token_type_hint":"refresh_token","client_id":current.id
                    ])
                    revoked=true;break
                } catch {
                    if attempt==0 { try? await Task.sleep(nanoseconds:500_000_000) }
                }
            }
        }
        var next=state;next.registrations[index].credentials=nil
        do { try persist(next) }
        catch { state=next;storageValid=false;throw error }
        if !revoked { throw ChatGPTProtocolError(message:"Выход выполнен на устройстве. Удалённый отзыв не подтверждён; отключи Replay в настройках ChatGPT.") }
    }
}
