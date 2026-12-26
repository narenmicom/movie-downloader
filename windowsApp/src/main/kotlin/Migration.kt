package house.movies

import java.security.*
import java.util.Base64
import kotlinx.serialization.*

/** The phone relays a snapshot over two pinned sessions. Only the old PC signs a cutover. */
class Migration(val db: Store, val cert: String, val ks: KeyStore) {
    fun snapshot(source: Link, target: Link): Household =
        synchronized(db) {
            require(source.pc == db.pc && source.cert == cert && target.pc != db.pc)
            db.load<Household>("frozen")?.let {
                require(it.target == target)
                return it
            }
            val records =
                listOf("house", "links", "offers", "devices", "visitors").associateWith {
                    db.read(it) ?: "{}"
                }
            Household(source, target, records)
        }

    fun stage(data: Household): String =
        synchronized(db) {
            require(data.target.pc == db.pc && data.target.cert == cert && data.source.pc != db.pc)
            require(db.read("frozen") == null && db.read("incoming") == null)
            require(db.read("house").orEmpty() in setOf("", "{}"))
            require(db.load<Household>("stage")?.source?.let { it == data.source } != false)
            db.save("stage", data)
            digest(json.encodeToString(data))
        }

    fun freeze(data: Household): Handoff =
        synchronized(db) {
            require(snapshot(data.source, data.target) == data)
            db.load<Handoff>("outgoing")?.let {
                return it
            }
            val proof =
                Handoff(
                    data.source,
                    data.target,
                    digest(json.encodeToString(data)),
                    Base64.getEncoder().encodeToString(ks.getCertificate("pc").encoded),
                )
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(ks.getKey("pc", charArrayOf()) as PrivateKey)
            signer.update(proof.bytesToSign())
            val signed = proof.copy(signature = Base64.getEncoder().encodeToString(signer.sign()))
            db.transaction {
                db.save("frozen", data)
                db.save("outgoing", signed)
            }
            signed
        }

    fun activate(proof: Handoff): String =
        synchronized(db) {
            if (db.load<Handoff>("incoming") == proof) return db.pc
            val data = requireNotNull(db.load<Household>("stage"))
            proof.verify(data.source.cert)
            require(
                proof.target == data.target &&
                    proof.source == data.source &&
                    proof.digest == digest(json.encodeToString(data))
            )
            require(db.read("house").orEmpty() in setOf("", "{}") && db.read("incoming") == null)
            val visitors =
                listOf("devices", "visitors")
                    .flatMap {
                        json
                            .decodeFromString<Map<String, Device>>(data.records.getValue(it))
                            .toList()
                    }
                    .filter { it.second.syncVerifier.isNotBlank() }
                    .toMap()
            require(visitors.keys.none { it in db.devices() })
            db.transaction {
                for (k in listOf("house", "links", "offers")) db.put(k, data.records.getValue(k))
                db.save("visitors", visitors)
                db.put("sync-epoch", uid())
                db.save("incoming", proof)
            }
            db.pc
        }
}
