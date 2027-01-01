package com.aurapos

import com.aurapos.importer.ProductImport
import com.aurapos.importer.SheetReader
import com.aurapos.model.Barcodes
import com.aurapos.model.PaymentMethod
import com.aurapos.model.Tender
import com.aurapos.model.discountedPrice
import com.aurapos.print.StickerSize
import com.aurapos.print.Sticker
import com.aurapos.print.Stickers
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class ImportTest {
    /** Written by openpyxl: compressed entries, two rows of one style, an empty row, a long numeric barcode. */
    private val workbook = Base64.decode(
        "UEsDBBQAAAAIABtPIV5Gx01IlQAAAM0AAAAQAAAAZG9jUHJvcHMvYXBwLnhtbE3PTQvCMAwG4L9SdreZih6kDkQ9ip68zy51hbYp" +
            "bYT67+0EP255ecgboi6JIia2mEXxLuRtMzLHDUDWI/o+y8qhiqHke64x3YGMsRoPpB8eA8OibdeAhTEMOMzit7Dp1C5GZ3XPlkJ3" +
            "sjpRJsPiWDQ6sScfq9wcChDneiU+ixNLOZcrBf+LU8sVU57mym/8ZAW/B7oXUEsDBBQAAAAIABtPIV7WMxFl7wAAACsCAAARAAAA" +
            "ZG9jUHJvcHMvY29yZS54bWzNklFLwzAQx7+K5L29tHMTQ5cXx54UBAeKbyG5bcGmCclJu29vWrcO0Q8g5CV3//zud5BGB6F9xOfo" +
            "A0aymG4G13ZJ6LBmR6IgAJI+olOpzIkuN/c+OkX5Gg8QlP5QB4Sa8xU4JGUUKRiBRZiJTDZGCx1RkY9nvNEzPnzGdoIZDdiiw44S" +
            "VGUFTI4Tw2loG7gCRhhhdOm7gGYmTtU/sVMH2Dk5JDun+r4v+8WUyztU8Pb0+DKtW9gukeo05lfJCjoFXLPL5NfFw2a3ZbLm9V3B" +
            "q3x2/F4sV2J5+z66/vC7Cjtv7N7+Y+OLoGzg17+QX1BLAwQUAAAACAAbTyFemVycIxAGAACcJwAAEwAAAHhsL3RoZW1lL3RoZW1l" +
            "MS54bWztWltz2jgUfu+v0Hhn9m0LxjaBtrQTc2l227SZhO1OH4URWI1seWSRhH+/RzYQy5YN7ZJNups8BCzp+85FR+foOHnz7i5i" +
            "6IaIlPJ4YNkv29a7ty/e4FcyJBFBMBmnr/DACqVMXrVaaQDDOH3JExLD3IKLCEt4FMvWXOBbGi8j1uq0291WhGlsoRhHZGB9Xixo" +
            "QNBUUVpvXyC05R8z+BXLVI1lowETV0EmuYi08vlsxfza3j5lz+k6HTKBbjAbWCB/zm+n5E5aiOFUwsTAamc/VmvH0dJIgILJfZQF" +
            "ukn2o9MVCDINOzqdWM52fPbE7Z+Mytp0NG0a4OPxeDi2y9KLcBwE4FG7nsKd9Gy/pEEJtKNp0GTY9tqukaaqjVNP0/d93+ubaJwK" +
            "jVtP02t33dOOicat0HgNvvFPh8Ouicar0HTraSYn/a5rpOkWaEJG4+t6EhW15UDTIABYcHbWzNIDll4p+nWUGtkdu91BXPBY7jmJ" +
            "Ef7GxQTWadIZljRGcp2QBQ4AN8TRTFB8r0G2iuDCktJckNbPKbVQGgiayIH1R4Ihxdyv/fWXu8mkM3qdfTrOa5R/aasBp+27m8+T" +
            "/HPo5J+nk9dNQs5wvCwJ8fsjW2GHJ247E3I6HGdCfM/29pGlJTLP7/kK6048Zx9WlrBdz8/knoxyI7vd9lh99k9HbiPXqcCzIteU" +
            "RiRFn8gtuuQROLVJDTITPwidhphqUBwCpAkxlqGG+LTGrBHgE323vgjI342I96tvmj1XoVhJ2oT4EEYa4pxz5nPRbPsHpUbR9lW8" +
            "3KOXWBUBlxjfNKo1LMXWeJXA8a2cPB0TEs2UCwZBhpckJhKpOX5NSBP+K6Xa/pzTQPCULyT6SpGPabMjp3QmzegzGsFGrxt1h2jS" +
            "PHr+BfmcNQockRsdAmcbs0YhhGm78B6vJI6arcIRK0I+Yhk2GnK1FoG2camEYFoSxtF4TtK0EfxZrDWTPmDI7M2Rdc7WkQ4Rkl43" +
            "Qj5izouQEb8ehjhKmu2icVgE/Z5ew0nB6ILLZv24fobVM2wsjvdH1BdK5A8mpz/pMjQHo5pZCb2EVmqfqoc0PqgeMgoF8bkePuV6" +
            "eAo3lsa8UK6CewH/0do3wqv4gsA5fy59z6XvufQ9odK3NyN9Z8HTi1veRm5bxPuuMdrXNC4oY1dyzcjHVK+TKdg5n8Ds/Wg+nvHt" +
            "+tkkhK+aWS0jFpBLgbNBJLj8i8rwKsQJ6GRbJQnLVNNlN4oSnkIbbulT9UqV1+WvuSi4PFvk6a+hdD4sz/k8X+e0zQszQ7dyS+q2" +
            "lL61JjhK9LHMcE4eyww7ZzySHbZ3oB01+/ZdduQjpTBTl0O4GkK+A226ndw6OJ6YkbkK01KQb8P56cV4GuI52QS5fZhXbefY0dH7" +
            "58FRsKPvPJYdx4jyoiHuoYaYz8NDh3l7X5hnlcZQNBRtbKwkLEa3YLjX8SwU4GRgLaAHg69RAvJSVWAxW8YDK5CifEyMRehw55dc" +
            "X+PRkuPbpmW1bq8pdxltIlI5wmmYE2eryt5lscFVHc9VW/Kwvmo9tBVOz/5ZrcifDBFOFgsSSGOUF6ZKovMZU77nK0nEVTi/RTO2" +
            "EpcYvOPmx3FOU7gSdrYPAjK5uzmpemUxZ6by3y0MCSxbiFkS4k1d7dXnm5yueiJ2+pd3wWDy/XDJRw/lO+df9F1Drn723eP6bpM7" +
            "SEycecURAXRFAiOVHAYWFzLkUO6SkAYTAc2UyUTwAoJkphyAmPoLvfIMuSkVzq0+OX9FLIOGTl7SJRIUirAMBSEXcuPv75Nqd4zX" +
            "+iyBbYRUMmTVF8pDicE9M3JD2FQl867aJguF2+JUzbsaviZgS8N6bp0tJ//bXtQ9tBc9RvOjmeAes4dzm3q4wkWs/1jWHvky3zlw" +
            "2zreA17mEyxDpH7BfYqKgBGrYr66r0/5JZw7tHvxgSCb/NbbpPbd4Ax81KtapWQrET9LB3wfkgZjjFv0NF+PFGKtprGtxtoxDHmA" +
            "WPMMoWY434dFmhoz1YusOY0Kb0HVQOU/29QNaPYNNByRBV4xmbY2o+ROCjzc/u8NsMLEjuHti78BUEsDBBQAAAAIABtPIV68lFOV" +
            "OAIAAIgHAAAYAAAAeGwvd29ya3NoZWV0cy9zaGVldDEueG1snVXfk9IwEP5XOn3wSUgp9OTO0hkBAUfPYQ7U59AuNEPa1HSBw7/e" +
            "pECvYHKjPpHd/b798W1JwoOQ2zIFQOc543k5cFPE4oGQMk4ho2VbFJCryFrIjKIy5YaUhQSaVKSME9/z7khGWe5GYeWbyygUO+Qs" +
            "h7l0yl2WUXkcAheHgdtxL44ntklRO0gUFnQDC8BvxVwqi9RZEpZBXjKROxLWA/dD52EWaHwF+M7gUDbOjp5kJcRWG5+SgevphoBD" +
            "jDoDVT97GAHnOpFq4+c5p1uX1MTm+ZJ9Us2uZlnREkaC/2AJpgO37zoJrOmO45M4zOA8z0uDY4o0CqU4OFLPGYWxPujaCsdyrc8C" +
            "pfIzVQijuRTJLkYnpxmEBFUj2k/iM29o4y3wyMGJRWJijWysEUXYCHk0cMbWSuyXqcZHaw3BxU4aGBMbY0ilZZCpfXwRbw2EmV1n" +
            "Ft9UIGpJ9ab8elO+LYOay3lDs+K9swTjrmzMgrc6pi3Z8MvWImUSS9OWbJxH04ps4K90b/oEJie8/kvvo/79Xc/zvI7f7QV3Idk3" +
            "t9LEdbzr4Owq2Au8dlADrhTv1op3/1txG9OmuA3/muI2zheT4jawRfFpt6n4jZDdvxQyqIUMLNU/7yRSk342whZb9yb9/rXA+E/C" +
            "i1avxCbWQktTX9OgIZV/I6Mtlf+273mmG4E07nH9Rj1SuWF56XBYq0Re+53KKE/3/slAUVRv3Eogiqw6puqpBKkBKr4WAi+Gfnbq" +
            "xzf6DVBLAwQUAAAACAAbTyFefPOj3FECAAD2CQAADQAAAHhsL3N0eWxlcy54bWzdVtuK2zAQ/RXhD6iTmDVxSfJQQ2ChLQu7D31V" +
            "YjkR6OLK8pL06zsjOXazq1kofatN8MwcnbkbZ9P7qxLPZyE8u2hl+m129r77nOf98Sw07z/ZThhAWus096C6U953TvCmR5JW+Wqx" +
            "KHPNpcl2GzPovfY9O9rB+G22yPLdprVmtiyzaICjXAv2ytU2q7mSByfDWa6lukbzCg1Hq6xjHlIRSAZL/yvCy6hhlqMfLY11aMxj" +
            "hPDowalUakpglUXDbtNx74Uze1ACJxjfQWyUX64dZHBy/LpcPWQzITwgyMG6Rri7OqNpt1Gi9UBw8nTGp7ddjqD3VoPQSH6yhocc" +
            "boxRALdHodQzjuhHe+f70rLY68cG28yw1JsICY1idBMV9P+nt+j7n92yTr5a/2WAakzQfw7WiycnWnkJ+qW9jz+FDoncRZ+sDJdj" +
            "m33HnVOzC3YYpPLSjNpZNo0w72oD954fYKnv/MP5RrR8UP5lArfZLH8TjRx0NZ16wrLGU7P8FWe4LKfNhFjSNOIimnpU3ekQRAYC" +
            "RB0vJLxF9uFKIxQnYmkEMSoOlQHFiSwqzv9Uz5qsJ2JUbusksiY5a5ITWSmkDjcVJ82p4EpXWlVFUZZUR+s6mUFN9a0s8Zf2RuWG" +
            "DCoORvq7XtPTpjfk4z2gZvrRhlCV0ptIVUr3GpF035BRVelpU3GQQU2B2h2Mn46DO5XmFAVOlcqNeoNppKooBHcxvaNlSXSnxDs9" +
            "H+otKYqqSiOIpTMoCgrBt5FGqAwwBwopivAdfPM9ym/fqXz+p7f7DVBLAwQUAAAACAAbTyFel4q7HMAAAAATAgAACwAAAF9yZWxz" +
            "Ly5yZWxznZK5bsMwDEB/xdCeMAfQIYgzZfEWBPkBVqIP2BIFikWdv6/apXGQCxl5PTwS3B5pQO04pLaLqRj9EFJpWtW4AUi2JY9p" +
            "zpFCrtQsHjWH0kBE22NDsFosPkAuGWa3vWQWp3OkV4hc152lPdsvT0FvgK86THFCaUhLMw7wzdJ/MvfzDDVF5UojlVsaeNPl/nbg" +
            "SdGhIlgWmkXJ06IdpX8dx/aQ0+mvYyK0elvo+XFoVAqO3GMljHFitP41gskP7H4AUEsDBBQAAAAIABtPIV40UMaGMAEAACICAAAP" +
            "AAAAeGwvd29ya2Jvb2sueG1sjVHRSsNAEPyVcB9gUtGCpemLRS2IFit9vySbZundbdjbtNqvd5MQLPji097OLMPM3PJMfCyIjsmX" +
            "dyHmphFpF2kaywa8jTfUQlCmJvZWdOVDGlsGW8UGQLxLb7NsnnqLwayWk9aW0+uFBEpBCgr2wB7hHH/5fk1OGLFAh/Kdm+HtwCQe" +
            "A3q8QJWbzCSxofMLMV4oiHW7ksm53MxGYg8sWP6Bd73JT1vEARFbfFg1kpt5poI1cpThYtC36vEEejxundATOgFeW4Fnpq7FcOhl" +
            "NEV6FWPoYZpjiQv+T41U11jCmsrOQ5CxRwbXGwyxwTaaJFgPuRks9nl0bKoxm6ipq6Z4gUrwphrtTZ4qqDFA9aYyUXHtp9xy0o9B" +
            "5/bufvagPXTOPSr2Hl7JVlPE6XtWP1BLAwQUAAAACAAbTyFeJB6boq0AAAD4AQAAGgAAAHhsL19yZWxzL3dvcmtib29rLnhtbC5y" +
            "ZWxztZE9DoMwDIWvEuUANVCpQwVMXVgrLhAF8yMSEsWuCrcvhQGQOnRhsp4tf+/JTp9oFHduoLbzJEZrBspky+zvAKRbtIouzuMw" +
            "T2oXrOJZhga80r1qEJIoukHYM2Se7pminDz+Q3R13Wl8OP2yOPAPMLxd6KlFZClKFRrkTMJotjbBUuLLTJaiqDIZiiqWcFog4skg" +
            "bWlWfbBPTrTneRc390WuzeMJrt8McHh0/gFQSwMEFAAAAAgAG08hXmWQeZIZAQAAzwMAABMAAABbQ29udGVudF9UeXBlc10ueG1s" +
            "rZNNTsMwEIWvEmVbJS4sWKCmG2ALXXABY08aq/6TZ1rS2zNO2kqgEhWFTax43rzPnpes3o8RsOid9diUHVF8FAJVB05iHSJ4rrQh" +
            "OUn8mrYiSrWTWxD3y+WDUMETeKooe5Tr1TO0cm+peOl5G03wTZnAYlk8jcLMakoZozVKEtfFwesflOpEqLlz0GBnIi5YUIqrhFz5" +
            "HXDqeztASkZDsZGJXqVjleitQDpawHra4soZQ9saBTqoveOWGmMCqbEDIGfr0XQxTSaeMIzPu9n8wWYKyMpNChE5sQR/x50jyd1V" +
            "ZCNIZKaveCGy9ez7QU5bg76RzeP9DGk35IFiWObP+HvGF/8bzvERwu6/P7G81k4af+aL4T9efwFQSwECFAMUAAAACAAbTyFeRsdN" +
            "SJUAAADNAAAAEAAAAAAAAAAAAAAAgAEAAAAAZG9jUHJvcHMvYXBwLnhtbFBLAQIUAxQAAAAIABtPIV7WMxFl7wAAACsCAAARAAAA" +
            "AAAAAAAAAACAAcMAAABkb2NQcm9wcy9jb3JlLnhtbFBLAQIUAxQAAAAIABtPIV6ZXJwjEAYAAJwnAAATAAAAAAAAAAAAAACAAeEB" +
            "AAB4bC90aGVtZS90aGVtZTEueG1sUEsBAhQDFAAAAAgAG08hXryUU5U4AgAAiAcAABgAAAAAAAAAAAAAAICBIggAAHhsL3dvcmtz" +
            "aGVldHMvc2hlZXQxLnhtbFBLAQIUAxQAAAAIABtPIV5886PcUQIAAPYJAAANAAAAAAAAAAAAAACAAZAKAAB4bC9zdHlsZXMueG1s" +
            "UEsBAhQDFAAAAAgAG08hXpeKuxzAAAAAEwIAAAsAAAAAAAAAAAAAAIABDA0AAF9yZWxzLy5yZWxzUEsBAhQDFAAAAAgAG08hXjRQ" +
            "xoYwAQAAIgIAAA8AAAAAAAAAAAAAAIAB9Q0AAHhsL3dvcmtib29rLnhtbFBLAQIUAxQAAAAIABtPIV4kHpuirQAAAPgBAAAaAAAA" +
            "AAAAAAAAAACAAVIPAAB4bC9fcmVscy93b3JrYm9vay54bWwucmVsc1BLAQIUAxQAAAAIABtPIV5lkHmSGQEAAM8DAAATAAAAAAAA" +
            "AAAAAACAATcQAABbQ29udGVudF9UeXBlc10ueG1sUEsFBgAAAAAJAAkAPgIAAIERAAAAAA==",
    )

    @Test
    fun readsAnExcelFile() {
        val plan = ProductImport.plan(SheetReader.read(workbook), emptyList(), emptyList())
        assertEquals(emptyList(), plan.problems)
        assertEquals(listOf("Polo & Tee", "Kurta"), plan.products.map { it.first.name })
        assertEquals(listOf("T-Shirts", "Kurta"), plan.newCategories.map { it.name })
        val (polo, opening) = plan.products[0]
        assertEquals(145050, polo.price)
        assertEquals("8964000123456", polo.variants[0].sku)
        assertEquals(8, polo.variants[1].sku.length)
        assertEquals(18, opening.values.sum())
        assertEquals(280000, plan.products[1].first.price)
    }

    @Test
    fun readsCsvWithQuotesAndSemicolons() {
        assertEquals(listOf(listOf("a", "b;c", "say \"hi\""), listOf("1", "", "3")), SheetReader.csv("a;\"b;c\";\"say \"\"hi\"\"\"\r\n1;;3\r\n"))
    }

    @Test
    fun reportsBadRowsAndLeavesExistingStylesAlone() {
        val first = ProductImport.plan(SheetReader.csv("name,category,price,style,barcode\nA,X,100,S1,111\n"), emptyList(), emptyList())
        val shop = first.products.map { it.first }
        val plan = ProductImport.plan(
            SheetReader.csv("name,category,price,style,barcode\nA,X,100,S1,222\nB,X,abc,S2,333\nC,X,100,S3,111\nD,X,100,S4,444\n"),
            shop, first.newCategories,
        )
        assertEquals(listOf("S1"), plan.existing)
        assertEquals(listOf("D"), plan.products.map { it.first.name })
        assertTrue(plan.problems.any { it.startsWith("Row 3") })
        assertTrue(plan.problems.any { "111 is already used" in it })
        assertTrue(plan.newCategories.isEmpty())
    }

    @Test
    fun stickersAreOnePagePerPiece() {
        val html = Stickers.html(List(3) { Sticker("Shop", "A<B", "M", "Rs 10", "12345678") }, StickerSize.SMALL)
        assertTrue("size:38mm 25mm" in html)
        assertEquals(3, html.split("<div class=\"s\">").size - 1)
        assertTrue("A&lt;B" in html)
        assertTrue(Barcodes.svg("12345678").startsWith("<svg "))
    }

    @Test
    fun bulkSalePricesAreWholeRupees() {
        assertEquals(1960_00, discountedPrice(2450_00, 20))
        assertEquals(842_00, discountedPrice(990_00, 15))
    }

    @Test
    fun aVoucherIsUsedBeforeOtherPayments() {
        val r = Tender.settle(1000_00, 0, 0, 0, 0, 1000_00, onKhata = false, voucher = 300_00)
        assertEquals(listOf(PaymentMethod.VOUCHER to 300_00L, PaymentMethod.CASH to 700_00L), r.payments.map { it.method to it.amount })
        assertEquals(300_00, r.change)
    }
}
