package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.util.Iban;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * Generates ISO 20022 XML (element order follows the schemas):
 *   pacs.008.001.08 — FI-to-FI Customer Credit Transfer (one per hop)
 *   pacs.002.001.10 — Payment Status Report (ACSP / ACCC / RJCT)
 *   camt.056.001.08 — FI-to-FI Payment Cancellation Request (recall)
 *   camt.029.001.09 — Resolution of Investigation (answer to a recall)
 * All text is XML-escaped; identifiers respect the Max35Text limit.
 */
@Service
public class IsoMessageBuilder {

    private static final String PACS008_NS = "urn:iso:std:iso:20022:tech:xsd:pacs.008.001.08";
    private static final String PACS002_NS = "urn:iso:std:iso:20022:tech:xsd:pacs.002.001.10";
    private static final String CAMT056_NS = "urn:iso:std:iso:20022:tech:xsd:camt.056.001.08";
    private static final String CAMT029_NS = "urn:iso:std:iso:20022:tech:xsd:camt.029.001.09";

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    public record Charge(BigDecimal amount, String currency, String agentBic) {}

    public record Pacs008(String msgId, String instrId, String endToEndId, String txId, UUID uetr,
                          BigDecimal settlementAmount, String settlementCurrency, LocalDate settlementDate,
                          BigDecimal instructedAmount, String instructedCurrency, BigDecimal exchangeRate,
                          String chargeBearerIso, List<Charge> charges,
                          String instructingAgent, String instructedAgent, List<String> intermediaryAgents,
                          String debtorName, String debtorAccount, String debtorAgent,
                          String creditorAgent, String creditorName, String creditorAccount,
                          String purposeCode, String remittanceInfo) {}

    public record Pacs002(String msgId, String originalMsgId, String originalEndToEndId, String originalTxId,
                          UUID uetr, String status, String reasonCode, String fromBic, String toBic) {}

    public record Camt056(String assignmentId, String caseId, String fromBic, String toBic,
                          String originalMsgId, String originalEndToEndId, String originalTxId, UUID uetr,
                          BigDecimal originalAmount, String originalCurrency, LocalDate originalSettlementDate,
                          String reasonCode) {}

    public record Camt029(String assignmentId, String caseId, String caseCreatorBic, String fromBic, String toBic,
                          String originalEndToEndId, String originalTxId, UUID uetr,
                          boolean accepted, String reasonCode) {}

    /** Prefix + 32 hex chars, cut to the 35-character ISO limit. */
    public static String newId(String prefix) {
        String id = prefix + UUID.randomUUID().toString().replace("-", "").toUpperCase();
        return id.length() > 35 ? id.substring(0, 35) : id;
    }

    public String buildPacs008(Pacs008 p) {
        Xml x = new Xml();
        x.openNs("Document", PACS008_NS).open("FIToFICstmrCdtTrf");
        x.open("GrpHdr")
                .leaf("MsgId", p.msgId())
                .leaf("CreDtTm", now())
                .leaf("NbOfTxs", "1")
                .open("SttlmInf").leaf("SttlmMtd", "INDA").close()
                .close();

        x.open("CdtTrfTxInf");
        x.open("PmtId")
                .leaf("InstrId", p.instrId())
                .leaf("EndToEndId", p.endToEndId())
                .leaf("TxId", p.txId())
                .leaf("UETR", p.uetr())
                .close();
        x.amount("IntrBkSttlmAmt", p.settlementCurrency(), p.settlementAmount());
        x.leaf("IntrBkSttlmDt", p.settlementDate());
        if (p.instructedAmount() != null) x.amount("InstdAmt", p.instructedCurrency(), p.instructedAmount());
        if (p.exchangeRate() != null) x.leaf("XchgRate", p.exchangeRate().stripTrailingZeros().toPlainString());
        x.leaf("ChrgBr", p.chargeBearerIso());
        for (Charge c : p.charges()) {
            x.open("ChrgsInf").amount("Amt", c.currency(), c.amount()).agent("Agt", c.agentBic()).close();
        }
        x.agent("InstgAgt", p.instructingAgent());
        x.agent("InstdAgt", p.instructedAgent());
        for (int i = 0; i < Math.min(3, p.intermediaryAgents().size()); i++) {
            x.agent("IntrmyAgt" + (i + 1), p.intermediaryAgents().get(i));
        }
        x.open("Dbtr").leaf("Nm", p.debtorName())
                .open("PstlAdr").leaf("Ctry", country(p.debtorAgent())).close()
                .close();
        x.account("DbtrAcct", p.debtorAccount());
        x.agent("DbtrAgt", p.debtorAgent());
        x.agent("CdtrAgt", p.creditorAgent());
        x.open("Cdtr").leaf("Nm", p.creditorName())
                .open("PstlAdr").leaf("Ctry", country(p.creditorAgent())).close()
                .close();
        x.account("CdtrAcct", p.creditorAccount());
        if (p.purposeCode() != null) x.open("Purp").leaf("Cd", p.purposeCode()).close();
        if (p.remittanceInfo() != null) x.open("RmtInf").leaf("Ustrd", p.remittanceInfo()).close();
        return x.done();
    }

    /** TxSts: ACSP accepted, settlement in process; ACCC credited to creditor; RJCT rejected. */
    public String buildPacs002(Pacs002 p) {
        Xml x = new Xml();
        x.openNs("Document", PACS002_NS).open("FIToFIPmtStsRpt");
        x.open("GrpHdr").leaf("MsgId", p.msgId()).leaf("CreDtTm", now()).close();
        x.open("OrgnlGrpInfAndSts")
                .leaf("OrgnlMsgId", p.originalMsgId())
                .leaf("OrgnlMsgNmId", "pacs.008.001.08")
                .close();
        x.open("TxInfAndSts")
                .leaf("OrgnlEndToEndId", p.originalEndToEndId())
                .leaf("OrgnlTxId", p.originalTxId())
                .leaf("OrgnlUETR", p.uetr())
                .leaf("TxSts", p.status());
        if (p.reasonCode() != null) x.open("StsRsnInf").open("Rsn").leaf("Cd", p.reasonCode()).close().close();
        x.agent("InstgAgt", p.fromBic()).agent("InstdAgt", p.toBic());
        return x.done();
    }

    public String buildCamt056(Camt056 c) {
        Xml x = new Xml();
        x.openNs("Document", CAMT056_NS).open("FIToFIPmtCxlReq");
        x.open("Assgnmt")
                .leaf("Id", c.assignmentId())
                .open("Assgnr").agent("Agt", c.fromBic()).close()
                .open("Assgne").agent("Agt", c.toBic()).close()
                .leaf("CreDtTm", now())
                .close();
        x.open("Case").leaf("Id", c.caseId()).open("Cretr").agent("Agt", c.fromBic()).close().close();
        x.open("Undrlyg").open("TxInf")
                .leaf("CxlId", c.caseId())
                .open("OrgnlGrpInf")
                    .leaf("OrgnlMsgId", c.originalMsgId())
                    .leaf("OrgnlMsgNmId", "pacs.008.001.08")
                .close()
                .leaf("OrgnlEndToEndId", c.originalEndToEndId())
                .leaf("OrgnlTxId", c.originalTxId())
                .leaf("OrgnlUETR", c.uetr())
                .amount("OrgnlIntrBkSttlmAmt", c.originalCurrency(), c.originalAmount())
                .leaf("OrgnlIntrBkSttlmDt", c.originalSettlementDate())
                .open("CxlRsnInf").open("Rsn").leaf("Cd", c.reasonCode()).close().close();
        return x.done();
    }

    /** Conf CNCL = cancelled as requested; RJCR = cancellation request rejected. */
    public String buildCamt029(Camt029 c) {
        String status = c.accepted() ? "CNCL" : "RJCR";
        Xml x = new Xml();
        x.openNs("Document", CAMT029_NS).open("RsltnOfInvstgtn");
        x.open("Assgnmt")
                .leaf("Id", c.assignmentId())
                .open("Assgnr").agent("Agt", c.fromBic()).close()
                .open("Assgne").agent("Agt", c.toBic()).close()
                .leaf("CreDtTm", now())
                .close();
        x.open("RslvdCase").leaf("Id", c.caseId()).open("Cretr").agent("Agt", c.caseCreatorBic()).close().close();
        x.open("Sts").leaf("Conf", status).close();
        x.open("CxlDtls").open("TxInfAndSts")
                .leaf("OrgnlEndToEndId", c.originalEndToEndId())
                .leaf("OrgnlTxId", c.originalTxId())
                .leaf("OrgnlUETR", c.uetr())
                .leaf("TxCxlSts", status);
        if (c.reasonCode() != null) {
            x.open("CxlStsRsnInf").open("Rsn").leaf("Cd", c.reasonCode()).close().close();
        }
        return x.done();
    }

    /** Characters 5-6 of a BIC are the ISO country code. */
    static String country(String bic) {
        return bic != null && bic.length() >= 6 ? bic.substring(4, 6) : null;
    }

    private static String now() {
        return OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DT_FMT);
    }

    /** Tiny indenting XML writer that escapes text. */
    private static final class Xml {
        private final StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        private final Deque<String> stack = new ArrayDeque<>();

        Xml openNs(String tag, String ns) {
            indent();
            sb.append('<').append(tag).append(" xmlns=\"").append(ns).append("\">\n");
            stack.push(tag);
            return this;
        }

        Xml open(String tag) {
            indent();
            sb.append('<').append(tag).append(">\n");
            stack.push(tag);
            return this;
        }

        Xml leaf(String tag, Object value) {
            if (value == null) return this;
            indent();
            sb.append('<').append(tag).append('>').append(escape(value.toString()))
              .append("</").append(tag).append(">\n");
            return this;
        }

        Xml amount(String tag, String currency, BigDecimal value) {
            indent();
            sb.append('<').append(tag).append(" Ccy=\"").append(escape(currency)).append("\">")
              .append(value.toPlainString()).append("</").append(tag).append(">\n");
            return this;
        }

        Xml agent(String tag, String bic) {
            if (bic == null) return this;
            return open(tag).open("FinInstnId").leaf("BICFI", bic).close().close();
        }

        Xml account(String tag, String id) {
            if (id == null) return this;
            open(tag).open("Id");
            if (Iban.isValid(id)) {
                leaf("IBAN", Iban.normalize(id));
            } else {
                open("Othr").leaf("Id", id).close();
            }
            return close().close();
        }

        Xml close() {
            String tag = stack.pop();
            indent();
            sb.append("</").append(tag).append(">\n");
            return this;
        }

        String done() {
            while (!stack.isEmpty()) close();
            return sb.toString();
        }

        private void indent() {
            sb.append("  ".repeat(stack.size()));
        }

        private static String escape(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;").replace("'", "&apos;");
        }
    }
}
